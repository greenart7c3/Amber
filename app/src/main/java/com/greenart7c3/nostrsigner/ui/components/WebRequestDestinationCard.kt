package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.callback_destination_clipboard
import com.greenart7c3.nostrsigner.commonsui.callback_destination_label
import com.greenart7c3.nostrsigner.commonsui.callback_insecure_http_warning
import com.greenart7c3.nostrsigner.commonsui.callback_origin_mismatch_warning
import com.greenart7c3.nostrsigner.commonsui.warning
import com.greenart7c3.nostrsigner.commonsui.web_request_origin
import com.greenart7c3.nostrsigner.commonsui.web_request_title
import com.greenart7c3.nostrsigner.service.CallbackDestination
import com.greenart7c3.nostrsigner.service.isOriginMismatch
import com.greenart7c3.nostrsigner.service.parseCallbackDestination
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import org.jetbrains.compose.resources.stringResource

@Composable
fun WebRequestDestinationCard(
    callBackUrl: String?,
    referrerOrigin: String?,
    modifier: Modifier = Modifier,
) {
    val destination = remember(callBackUrl) { parseCallbackDestination(callBackUrl) }
    val mismatch = isOriginMismatch(referrerOrigin, destination)
    val isCleartext = destination is CallbackDestination.WebUrl && destination.isCleartext
    val hasWarning = mismatch || isCleartext
    val borderColor = if (hasWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant
    val containerColor = if (hasWarning) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WebRequestDestinationHeader(hasWarning = hasWarning)
            WebRequestDestinationBody(destination = destination, referrerOrigin = referrerOrigin)
            if (mismatch) {
                Text(
                    text = stringResource(Res.string.callback_origin_mismatch_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (isCleartext) {
                Text(
                    text = stringResource(Res.string.callback_insecure_http_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun WebRequestDestinationHeader(hasWarning: Boolean) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (hasWarning) Icons.Default.Warning else Icons.Default.Info,
            contentDescription = stringResource(if (hasWarning) Res.string.warning else Res.string.web_request_title),
            tint = if (hasWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(Res.string.web_request_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (hasWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ColumnScope.WebRequestDestinationBody(
    destination: CallbackDestination,
    referrerOrigin: String?,
) {
    if (!referrerOrigin.isNullOrBlank()) {
        Text(
            text = stringResource(Res.string.web_request_origin, referrerOrigin),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    when (destination) {
        is CallbackDestination.WebUrl -> {
            Text(
                text = stringResource(Res.string.callback_destination_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = destination.origin,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (destination.displayUrl != destination.origin) {
                Text(
                    text = destination.displayUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        CallbackDestination.Clipboard -> {
            Text(
                text = stringResource(Res.string.callback_destination_clipboard),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        is CallbackDestination.Invalid -> {
            Text(
                text = destination.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@PreviewsLightDark
@Composable
private fun WebRequestDestinationCardPreview() {
    AmberPreview {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WebRequestDestinationCard(
                callBackUrl = "https://client.example.com/callback?sig=",
                referrerOrigin = "https://client.example.com",
            )
            WebRequestDestinationCard(
                callBackUrl = "http://evil.invalid/steal?sig=",
                referrerOrigin = "https://trusted.example.com",
            )
            WebRequestDestinationCard(
                callBackUrl = null,
                referrerOrigin = null,
            )
        }
    }
}
