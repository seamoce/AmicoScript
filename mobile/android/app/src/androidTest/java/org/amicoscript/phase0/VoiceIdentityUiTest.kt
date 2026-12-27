package org.amicoscript.phase0

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class VoiceIdentityUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp

    @Test fun reviewRequiresSeparateConsentAndForgetLeavesTheConfirmedName() {
        assumeTrue(BuildConfig.VOICE_IDENTITY_PROTOTYPE && InstrumentationRegistry.getArguments().getString("identityUi") == "true")
        nativeModels(app)
        val root = File(app.noBackupFilesDir, "synthetic-identity-ui").apply { mkdirs() }
        val clip = syntheticClip(root, "demo", 14L * SAMPLE_RATE, listOf(Tone(0.0, 3.5, 0), Tone(5.5, 9.0, 0, 1)))
        val name = "Fixture ${UUID.randomUUID().toString().take(6)}"
        val labels = SpeakerLabels(voices = listOf("a", "b"), turns = listOf(
            VoiceTurn(0.0, 3.5, "a"), VoiceTurn(5.5, 9.0, "a"), VoiceTurn(9.5, 13.0, "b")), names = mapOf("a" to name))
        val saved = AtomicReference<SpeakerLabels?>()
        val id = AtomicReference<String?>()
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme {
                        ReviewSpeakers(labels, emptyList(), emptyList(), close = {}, playing = null, sample = {}, save = { saved.set(it); true },
                            identity = app.voiceIdentity, clip = clip, enabled = true)
                    }
                }
            }
            click(R.string.identity_remember)
            click(R.string.cancel)
            assertTrue(runBlocking { app.voiceIdentity.roster().orEmpty().none { it.name == name } })
            click(R.string.identity_remember)
            click(R.string.identity_confirm_enroll)
            await { text(app.getString(R.string.identity_remembered)) != null }
            id.set(runBlocking { app.voiceIdentity.roster().orEmpty().single { it.name == name }.id })
            assertNull(saved.get())
            click(R.string.speaker_use_names)
            await { saved.get()?.confirmed == true }
            instrumentation.runOnMainSync { activity.setContent { MaterialTheme { NotebookVoiceProfiles(app.voiceIdentity) } } }
            await { text(name) != null }
            click(R.string.identity_rename)
            val renamed = "$name changed"
            await {
                val editor = find(instrumentation.uiAutomation.rootInActiveWindow) { it.isEditable }
                editor?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, renamed)
                }) == true
            }
            click(R.string.save)
            await { text(renamed) != null }
            assertTrue(runBlocking { app.voiceIdentity.roster().orEmpty().any { it.id == id.get() && it.name == renamed } })
            click(R.string.identity_forget)
            await { text(app.getString(R.string.identity_forget_confirm, renamed)) != null }
            click(R.string.identity_confirm_forget)
            await { text(app.getString(R.string.identity_profiles_empty)) != null }
            assertTrue(saved.get()?.names?.get("a") == name)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            root.deleteRecursively() // only generated fixtures
            id.get()?.let { enrolled ->
                runBlocking { app.voiceIdentity.roster().orEmpty().firstOrNull { it.id == enrolled }?.let { app.voiceIdentity.forget(it) } }
            }
        }
    }

    private fun click(label: Int) = await {
        var node = text(app.getString(label))
        while (node != null && !node.isClickable) node = node.parent
        node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun text(label: String) = find(instrumentation.uiAutomation.rootInActiveWindow) { it.text?.toString() == label }

    private fun find(node: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), predicate)?.let { return it }
        return null
    }

    private fun await(condition: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!condition()) {
            check(SystemClock.elapsedRealtime() - start < 12_000) { "Expected UI state not reached" }
            SystemClock.sleep(70)
        }
    }
}
