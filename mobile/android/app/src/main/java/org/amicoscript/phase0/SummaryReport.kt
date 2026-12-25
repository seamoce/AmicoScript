package org.amicoscript.phase0

import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal const val SUPPORT_EMAIL = "amicoscript@gmail.com"

/** [label] is what the user reads; [code] stays in English so reports are easy to sort. */
internal enum class ReportReason(@StringRes val label: Int, val code: String) {
    OFFENSIVE(R.string.report_offensive, "offensive or harmful"),
    WRONG(R.string.report_wrong, "wrong or misleading"),
    OTHER(R.string.report_other, "other"),
}

/** The summary goes in only when [summary] is given, because it repeats what was said in the recording. */
internal fun reportBody(reason: ReportReason, version: String, model: String, summary: SummaryNotes?): String = buildString {
    append("Reason: ${reason.code}\nApp: $version\nModel: $model\n")
    if (summary != null) append("\nSummary:\n").append(summary.points.joinToString("\n") { "- ${it.text}" }).append('\n')
}

@Composable
internal fun SummaryReportDialog(notes: SummaryNotes, close: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var reason by rememberSaveable { mutableStateOf(ReportReason.OFFENSIVE) }
    var include by rememberSaveable { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.report_summary)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.selectableGroup()) {
                    ReportReason.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = reason == option, role = Role.RadioButton,
                            onClick = { reason = option }), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RadioButton(selected = reason == option, onClick = null)
                            Text(stringResource(option.label))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = include, role = Role.Checkbox, onValueChange = { include = it }),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked = include, onCheckedChange = null)
                    Text(stringResource(R.string.report_include))
                }
                Text(stringResource(R.string.report_detail, SUPPORT_EMAIL), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                if (failed) Text(stringResource(R.string.report_failed, SUPPORT_EMAIL), color = colors.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                val body = reportBody(reason, "${info.versionName} (${info.longVersionCode})", "Gemma 4 E2B", notes.takeIf { include })
                val uri = Uri.parse("mailto:$SUPPORT_EMAIL?subject=${Uri.encode("AmicoScript summary report")}&body=${Uri.encode(body)}")
                if (runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, uri)) }.isSuccess) close() else failed = true
            }) { Text(stringResource(R.string.report_open_email)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } })
}
