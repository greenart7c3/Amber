package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.copy
import com.greenart7c3.nostrsigner.commonsui.crash_report_send_anonymously
import com.greenart7c3.nostrsigner.commonsui.crash_report_send_prompt
import com.greenart7c3.nostrsigner.commonsui.crashreport_found
import com.greenart7c3.nostrsigner.commonsui.crashreport_found_send
import com.greenart7c3.nostrsigner.commonsui.d_copied_clipboard
import com.greenart7c3.nostrsigner.commonsui.d_crash_report_send_failed
import com.greenart7c3.nostrsigner.commonsui.d_crash_report_sent
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun CrashReportDialog(
    report: String,
    account: DesktopAccount,
) {
    var edited by remember(report) { mutableStateOf(report) }
    var sending by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(maxWidth = 640.dp),
        title = { Text(stringResource(Res.string.crashreport_found)) },
        text = {
            CrashReportEditor(
                report = edited,
                enabled = !sending,
                onReportChange = { edited = it },
            )
        },
        confirmButton = {
            CrashReportActions(
                report = edited,
                account = account,
                sending = sending,
                onSendingChange = { sending = it },
            )
        },
        dismissButton = {
            AmberTextButton(
                text = stringResource(Res.string.cancel),
                enabled = !sending,
                onClick = { CrashReporter.dismiss() },
            )
        },
    )
}

@Composable
private fun CrashReportEditor(
    report: String,
    enabled: Boolean,
    onReportChange: (String) -> Unit,
) {
    val windowHeight = LocalWindowContentSize.current.height
    val scroll = rememberScrollState()
    val bodyMax = responsiveDialogBodyMaxHeight(windowHeight, maxCap = 440.dp)
    val editorMax = responsiveDialogBodyMaxHeight(windowHeight, maxCap = 360.dp, chromeReserve = 260.dp, minHeight = 100.dp)
    val editorMin = minOf(180.dp, editorMax)
    Column(Modifier.heightIn(max = bodyMax).touchDragScroll(scroll).verticalScroll(scroll)) {
        Text(
            stringResource(Res.string.crash_report_send_prompt),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = report,
            onValueChange = onReportChange,
            enabled = enabled,
            colors = amberOutlinedTextFieldColors(),
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth().heightIn(min = editorMin, max = editorMax).bringIntoViewOnFocusAndResize(),
        )
    }
}

@Composable
private fun CrashReportActions(
    report: String,
    account: DesktopAccount,
    sending: Boolean,
    onSendingChange: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val copyText = rememberCopyText()
    val send = { anonymous: Boolean ->
        onSendingChange(true)
        scope.launch {
            if (CrashReporter.send(account, report, anonymous)) {
                Toaster.toast(getStringBlocking(Res.string.d_crash_report_sent))
            } else {
                Toaster.toast(getStringBlocking(Res.string.d_crash_report_send_failed))
            }
            onSendingChange(false)
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AmberTextButton(
            text = stringResource(Res.string.copy),
            enabled = !sending,
            onClick = {
                copyText(report)
                Toaster.toast(getStringBlocking(Res.string.d_copied_clipboard))
            },
        )
        AmberTextButton(
            text = stringResource(Res.string.crash_report_send_anonymously),
            enabled = !sending && report.isNotBlank(),
            onClick = { send(true) },
        )
        AmberTextButton(
            text = if (sending) stringResource(Res.string.d_working) else stringResource(Res.string.crashreport_found_send),
            enabled = !sending && report.isNotBlank(),
            onClick = { send(false) },
        )
    }
}
