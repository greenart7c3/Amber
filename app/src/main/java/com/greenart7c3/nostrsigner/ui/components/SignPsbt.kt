package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.greenart7c3.nostrsigner.common.psbt.DecodedPsbt
import com.greenart7c3.nostrsigner.common.psbt.DecodedPsbtOutput
import com.greenart7c3.nostrsigner.common.psbt.PsbtDecoder
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.psbt_change
import com.greenart7c3.nostrsigner.commonsui.psbt_decode_error
import com.greenart7c3.nostrsigner.commonsui.psbt_fee
import com.greenart7c3.nostrsigner.commonsui.psbt_raw
import com.greenart7c3.nostrsigner.commonsui.psbt_sending
import com.greenart7c3.nostrsigner.commonsui.requests_message
import com.greenart7c3.nostrsigner.commonsui.sign_psbt
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import org.jetbrains.compose.resources.stringResource

internal fun decodePsbtSafely(psbtHex: String, pubKey: ByteArray): DecodedPsbt = try {
    PsbtDecoder.decode(psbtHex, pubKey)
} catch (e: Exception) {
    DecodedPsbt(emptyList(), 0L, 0L, null, e.message ?: "Failed to decode PSBT")
} catch (_: OutOfMemoryError) {
    DecodedPsbt(emptyList(), 0L, 0L, null, "PSBT is too large to decode")
}

@Composable
fun SignPsbt(
    psbtHex: String,
    decoded: DecodedPsbt,
    shouldRunOnAccept: Boolean?,
    packageName: String?,
    onAccept: (RememberType) -> Unit,
    onReject: (RememberType) -> Unit,
    modifier: Modifier = Modifier,
    certificateMismatch: Boolean = false,
    callBackUrl: String? = null,
    referrerOrigin: String? = null,
) {
    var rememberType by remember { mutableStateOf(RememberType.NEVER) }

    Column(modifier) {
        if (certificateMismatch) CertificateMismatchWarningCard(Modifier.padding(vertical = 8.dp))
        if (packageName == null) WebRequestDestinationCard(callBackUrl, referrerOrigin, Modifier.padding(vertical = 8.dp))
        LocalAppIcon(packageName)

        val message = stringResource(Res.string.sign_psbt)

        Text(
            buildAnnotatedString {
                append(stringResource(Res.string.requests_message, message))
            },
            fontSize = 18.sp,
        )
        Spacer(Modifier.size(8.dp))

        PsbtBody(psbtHex = psbtHex, decoded = decoded)

        Spacer(Modifier.weight(1f))

        RememberMyChoice(
            shouldRunAcceptOrReject = shouldRunOnAccept,
            packageName = packageName,
            alwaysShow = false,
            onAccept = onAccept,
            onReject = onReject,
            onChange = { rememberType = it },
        )

        AcceptRejectButtons(
            onAccept = { onAccept(rememberType) },
            onReject = { onReject(rememberType) },
        )
    }
}

@Composable
fun BunkerSignPsbt(
    psbtHex: String,
    decoded: DecodedPsbt,
    shouldRunOnAccept: Boolean?,
    appName: String,
    onAccept: (RememberType) -> Unit,
    onReject: (RememberType) -> Unit,
    modifier: Modifier = Modifier,
    iconUrl: String = "",
) {
    var rememberType by remember { mutableStateOf(RememberType.NEVER) }

    Column(modifier) {
        RemoteAppIcon(iconUrl, appName)

        val message = stringResource(Res.string.sign_psbt)

        Text(
            buildAnnotatedString {
                withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(appName)
                }
                append(" requests $message")
            },
            fontSize = 18.sp,
        )
        Spacer(Modifier.size(8.dp))

        PsbtBody(psbtHex = psbtHex, decoded = decoded)

        Spacer(Modifier.weight(1f))

        RememberMyChoice(
            shouldRunAcceptOrReject = shouldRunOnAccept,
            packageName = null,
            alwaysShow = true,
            onAccept = onAccept,
            onReject = onReject,
            onChange = { rememberType = it },
        )

        AcceptRejectButtons(
            onAccept = { onAccept(rememberType) },
            onReject = { onReject(rememberType) },
        )
    }
}

@Composable
private fun ColumnScope.PsbtBody(psbtHex: String, decoded: DecodedPsbt) {
    val parseError = decoded.parseError
    if (parseError != null) {
        Card(modifier = Modifier.fillMaxWidth(), border = amoledBorder()) {
            Column(Modifier.padding(8.dp)) {
                Text(
                    stringResource(Res.string.psbt_decode_error, parseError),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Spacer(Modifier.size(8.dp))
        RawPsbtCard(psbtHex)
        return
    }

    val sending = decoded.outputs.filterNot { it.isChange }
    val change = decoded.outputs.filter { it.isChange }

    if (sending.isNotEmpty()) {
        SectionCard(
            title = stringResource(Res.string.psbt_sending),
            totalSats = decoded.totalSent,
            entries = sending,
        )
        Spacer(Modifier.size(8.dp))
    }

    if (change.isNotEmpty()) {
        SectionCard(
            title = stringResource(Res.string.psbt_change),
            totalSats = decoded.totalChange,
            entries = change,
        )
        Spacer(Modifier.size(8.dp))
    }

    decoded.feeSats?.let {
        Card(modifier = Modifier.fillMaxWidth(), border = amoledBorder()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(Res.string.psbt_fee), fontWeight = FontWeight.Bold)
                Text(formatSats(it))
            }
        }
        Spacer(Modifier.size(8.dp))
    }

    RawPsbtCard(psbtHex)
}

@Composable
private fun SectionCard(title: String, totalSats: Long, entries: List<DecodedPsbtOutput>) {
    Card(modifier = Modifier.fillMaxWidth(), border = amoledBorder()) {
        Column(Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontWeight = FontWeight.Bold)
                Text(formatSats(totalSats), fontWeight = FontWeight.Bold)
            }
            entries.forEach { output ->
                Spacer(Modifier.size(6.dp))
                Column {
                    Text(
                        output.address ?: output.scriptPubKeyHex,
                        fontSize = 13.sp,
                    )
                    Text(
                        formatSats(output.valueSats),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun RawPsbtCard(psbtHex: String) {
    var expanded by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth(), border = amoledBorder()) {
        Column(Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(Res.string.psbt_raw), fontWeight = FontWeight.Bold)
                Text(
                    text = if (expanded) "Hide" else "Show",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (expanded) {
                Text(
                    truncateForPreview(psbtHex),
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = 12.sp,
                )
            }
        }
    }
}

private fun formatSats(sats: Long): String = "$sats sats"
private fun previewDecodedPsbt() = DecodedPsbt(
    outputs = listOf(
        DecodedPsbtOutput(
            valueSats = 50_000,
            scriptPubKeyHex = "0014751e76e8199196d454941c45d1b3a323f1433bd6",
            address = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4",
            isChange = false,
        ),
        DecodedPsbtOutput(
            valueSats = 12_345,
            scriptPubKeyHex = "0014841b80d2cc75f5345c482af96294d04fdd66b2b7",
            address = "bc1qssdcp5kvwh6nghzg9tuk99xsflwkdv4hgvq58q",
            isChange = true,
        ),
    ),
    totalSent = 50_000,
    totalChange = 12_345,
    feeSats = 500,
    parseError = null,
)

@PreviewsLightDark
@Composable
private fun SignPsbtPreview() {
    AmberPreview {
        SignPsbt(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp)
                .padding(16.dp),
            psbtHex = "70736274ff0100710200000001",
            decoded = previewDecodedPsbt(),
            shouldRunOnAccept = null,
            packageName = null,
            onAccept = {},
            onReject = {},
        )
    }
}

@PreviewsLightDark
@Composable
private fun BunkerSignPsbtPreview() {
    AmberPreview {
        BunkerSignPsbt(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp)
                .padding(16.dp),
            psbtHex = "70736274ff0100710200000001",
            decoded = previewDecodedPsbt(),
            shouldRunOnAccept = null,
            appName = "Amethyst",
            onAccept = {},
            onReject = {},
        )
    }
}
