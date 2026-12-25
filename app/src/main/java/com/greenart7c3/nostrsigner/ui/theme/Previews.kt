package com.greenart7c3.nostrsigner.ui.theme

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.service.AppLockManager
import com.greenart7c3.nostrsigner.ui.LocalAppLock
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow

@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
annotation class PreviewsLightDark

@Composable
fun AmberPreview(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val inMemorySettingsStore = remember {
        object : SettingsStore {
            override var settings = AmberSettings()
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
    }
    val previewAppLock = remember { AppLockManager(settingsProvider = { inMemorySettingsStore.settings }) }
    CompositionLocalProvider(
        LocalSettingsStore provides inMemorySettingsStore,
        LocalAppLock provides previewAppLock,
    ) {
        NostrSignerTheme {
            Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
                content()
            }
        }
    }
}

private const val PREVIEW_PUBKEY = "460c25e682fda7832b52d1f22d3d22b3176d972f60dcdc3212ed8c92ef85065c"

fun previewAccount(name: String = "Preview Account"): Account = Account(
    signer = NostrSignerInternal(KeyPair(pubKey = PREVIEW_PUBKEY.hexToByteArray())),
    name = MutableStateFlow(name),
    picture = MutableStateFlow(""),
    signPolicy = 1,
    didBackup = true,
    scope = CoroutineScope(Dispatchers.Default),
)
