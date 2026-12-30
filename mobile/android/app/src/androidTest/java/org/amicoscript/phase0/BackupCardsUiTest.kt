package org.amicoscript.phase0

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Fake jobs only: no backup, provider or private library writes. */
@RunWith(AndroidJUnit4::class)
class BackupCardsUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val operation = mutableStateOf<Operation?>(null)
    private val result = mutableStateOf<BackupResult?>(null)

    @Test fun savingDoesNotMoveTheOtherCardAndFinishingDisablesCancel() {
        show(font = 1f, dark = false) { scenario ->
            val before = bounds(await(R.string.backup_choose))
            scenario.onActivity { operation.value = Operation("save", BACKUP_SAVE, context.getString(R.string.backup_saving)) }
            assertTrue(await(R.string.cancel).isEnabled)
            val choose = await(R.string.backup_choose)
            assertEquals(before, bounds(choose))
            assertFalse(choose.isEnabled)
            scenario.onActivity { operation.value = operation.value!!.copy(message = context.getString(R.string.backup_finishing), pausing = true) }
            assertFalse(await(R.string.cancel) { !it.isEnabled }.isEnabled)
        }
    }

    @Test fun darkCardsAtDoubleTextScaleKeepTheActionsReachable() {
        show(font = 2f, dark = true) { scenario ->
            assertTrue(await(R.string.backup_save, scroll = true).isEnabled)
            scenario.onActivity { result.value = BackupResult(0, 2) }
            assertTrue(await(R.string.backup_go_library, scroll = true).isEnabled)
        }
    }

    private fun show(font: Float, dark: Boolean, check: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, font)) {
                    MaterialTheme(if (dark) notebookDark else notebookLight, typography = notebookType) {
                        val op = operation.value
                        val progress = if (op == null) null else BackupProgress(
                            if (op.pausing) BackupStep.Finishing else BackupStep.Saving, .38f, BackupPosition(9, 24))
                        BackupCards(24, 1_200_000_000L, op, progress, result.value, {}, {}, {}, {})
                    }
                }
            } }
            check(scenario)
        }
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun await(label: Int, scroll: Boolean = false, matches: (AccessibilityNodeInfo) -> Boolean = { true }): AccessibilityNodeInfo {
        val text = context.getString(label)
        val until = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < until) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            val found = find(root) { it.isVisibleToUser && it.text?.toString() == text && matches(it) }
            if (found != null) return found
            if (scroll) find(root) { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            SystemClock.sleep(120)
        }
        error("Backup action not reachable: $text")
    }

    private fun find(node: AccessibilityNodeInfo?, accepts: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || accepts(node)) return node
        return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), accepts) }
    }
}
