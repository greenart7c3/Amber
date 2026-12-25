package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.for_all_relays
import com.greenart7c3.nostrsigner.commonsui.for_this_relay_only
import com.greenart7c3.nostrsigner.commonsui.relay_auth_request
import com.greenart7c3.nostrsigner.commonsui.relay_auth_scope
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import com.greenart7c3.nostrsigner.ui.theme.previewAccount
import org.jetbrains.compose.resources.stringResource

enum class RelayAuthScope {
    SPECIFIC,
    ALL,
}

@Composable
fun BunkerRelayAuthScreen(
    appName: String,
    relayUrl: String,
    shouldAcceptOrReject: Boolean?,
    defaultScope: RelayAuthScope,
    account: Account,
    onAccept: (RememberType, RelayAuthScope) -> Unit,
    onReject: (RememberType, RelayAuthScope) -> Unit,
    modifier: Modifier = Modifier,
    iconUrl: String = "",
    certificateMismatch: Boolean = false,
    isWebRequest: Boolean = false,
    callBackUrl: String? = null,
    referrerOrigin: String? = null,
) {
    var rememberType by remember { mutableStateOf(RememberType.NEVER) }
    var scope by remember { mutableStateOf(defaultScope) }
    val currentOnAccept by rememberUpdatedState(onAccept)
    val currentOnReject by rememberUpdatedState(onReject)

    if (shouldAcceptOrReject != null) {
        LaunchedEffect(Unit) {
            if (shouldAcceptOrReject) {
                currentOnAccept(RememberType.entries[0], scope)
            } else {
                currentOnReject(RememberType.entries[0], scope)
            }
        }
    }

    Column(
        modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (certificateMismatch) CertificateMismatchWarningCard(Modifier.padding(vertical = 8.dp))
        if (isWebRequest) WebRequestDestinationCard(callBackUrl, referrerOrigin, Modifier.padding(vertical = 8.dp))
        RelayAuthRequestHeader(
            appName = appName,
            relayUrl = relayUrl,
            iconUrl = iconUrl,
            account = account,
        )

        Spacer(modifier = Modifier.weight(1f))

        RelayAuthScopeSelector(
            scope = scope,
            onSelect = { scope = it },
        )

        Spacer(Modifier.size(8.dp))

        RememberMyChoice(
            shouldRunAcceptOrReject = null,
            packageName = null,
            alwaysShow = true,
            onAccept = { onAccept(it, scope) },
            onReject = { onReject(it, scope) },
            onChange = { rememberType = it },
        )

        AcceptRejectButtons(
            onAccept = { onAccept(rememberType, scope) },
            onReject = { onReject(rememberType, scope) },
        )
    }
}

@Composable
private fun ColumnScope.RelayAuthRequestHeader(
    appName: String,
    relayUrl: String,
    iconUrl: String,
    account: Account,
) {
    Spacer(Modifier.size(16.dp))

    RemoteAppIcon(iconUrl, appName)

    Text(
        buildAnnotatedString {
            withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                append(appName)
            }
            append(" ")
            append(stringResource(Res.string.relay_auth_request, ""))
        },
        fontSize = 18.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    )

    Spacer(Modifier.size(8.dp))

    Text(
        relayUrl,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    )

    Spacer(Modifier.size(16.dp))

    SigningAs(account)
}

@Composable
private fun RelayAuthScopeSelector(
    scope: RelayAuthScope,
    onSelect: (RelayAuthScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    LabeledBorderBox(
        label = stringResource(Res.string.relay_auth_scope),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        AmberToggles(
            selected = scope,
            options = listOf(RelayAuthScope.SPECIFIC, RelayAuthScope.ALL),
            onSelect = onSelect,
            label = {
                stringResource(
                    when (it) {
                        RelayAuthScope.SPECIFIC -> Res.string.for_this_relay_only
                        RelayAuthScope.ALL -> Res.string.for_all_relays
                    },
                )
            },
        )
    }
}

@PreviewsLightDark
@Composable
private fun BunkerRelayAuthScreenPreview() {
    AmberPreview {
        BunkerRelayAuthScreen(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp)
                .padding(16.dp),
            appName = "Amethyst",
            relayUrl = "wss://relay.damus.io",
            shouldAcceptOrReject = null,
            defaultScope = RelayAuthScope.SPECIFIC,
            account = previewAccount(),
            onAccept = { _, _ -> },
            onReject = { _, _ -> },
        )
    }
}
