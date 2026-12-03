package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import coil3.compose.AsyncImage
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.service.AppIconStore
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import java.io.File

@Composable
fun AppAvatar(
    modifier: Modifier = Modifier,
    iconUrl: String? = null,
    packageName: String? = null,
    name: String = "",
    size: Dp = 48.dp,
) {
    val avatarModifier = modifier
        .size(size)
        .clip(CircleShape)

    val context = LocalContext.current
    val loadRemoteIcons = !BuildFlavorChecker.isOfflineFlavor() && LocalSettingsStore.current.settings.loadAppIcons
    val model: Any? = remember(iconUrl, loadRemoteIcons) {
        avatarModel(iconUrl, loadRemoteIcons) { AppIconStore.isStoredIcon(context, it) }
    }

    val systemIcon = if (model == null) rememberAppIcon(packageName) else null

    when {
        model != null -> {
            AsyncImage(
                model = model,
                contentDescription = name.ifBlank { null },
                modifier = avatarModifier,
            )
        }

        systemIcon != null -> {
            Image(
                bitmap = systemIcon.toBitmap().asImageBitmap(),
                contentDescription = name.ifBlank { null },
                contentScale = ContentScale.Crop,
                modifier = avatarModifier,
            )
        }

        else -> {
            Box(
                modifier = avatarModifier.background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value / 2).sp,
                )
            }
        }
    }
}

internal fun avatarModel(iconUrl: String?, loadRemoteIcons: Boolean, isStoredIcon: (String) -> Boolean): Any? = when {
    iconUrl.isNullOrBlank() -> null
    isRemoteIconUrl(iconUrl) -> if (loadRemoteIcons) iconUrl else null
    isStoredIcon(iconUrl) -> File(iconUrl)
    else -> null
}

internal fun isRemoteIconUrl(iconUrl: String): Boolean = iconUrl.startsWith("https://", ignoreCase = true)

@PreviewsLightDark
@Composable
private fun AppAvatarPlaceholderPreview() {
    AmberPreview {
        Box(Modifier.padding(8.dp)) {
            AppAvatar(name = "Amethyst")
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AppAvatarNoNamePreview() {
    AmberPreview {
        Box(Modifier.padding(8.dp)) {
            AppAvatar()
        }
    }
}
