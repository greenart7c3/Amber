package com.greenart7c3.nostrsigner.models

import com.greenart7c3.nostrsigner.ui.BiometricsTimeType
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import kotlinx.coroutines.flow.MutableStateFlow

val defaultAppRelays = listOf(
    RelayUrlNormalizer.normalize("wss://auth.nostr1.com/"),
    RelayUrlNormalizer.normalize("wss://bucket.coracle.social/"),
    RelayUrlNormalizer.normalize("wss://nrs.primal.net/"),
    RelayUrlNormalizer.normalize("wss://relay.nip46.com/"),
)

val defaultIndexerRelays = listOf(
    RelayUrlNormalizer.normalize("wss://purplepag.es/"),
    RelayUrlNormalizer.normalize("wss://user.kindpag.es/"),
    RelayUrlNormalizer.normalize("wss://profiles.nostr1.com/"),
    RelayUrlNormalizer.normalize("wss://directory.yabu.me/"),
    RelayUrlNormalizer.normalize("wss://indexer.coracle.social/"),
)

data class AmberSettings(
    val defaultRelays: List<NormalizedRelayUrl> = defaultAppRelays,
    val defaultProfileRelays: List<NormalizedRelayUrl> = defaultIndexerRelays,
    val lastBiometricsTime: Long = 0,
    val useAuth: Boolean = false,
    val biometricsTimeType: BiometricsTimeType = BiometricsTimeType.EVERY_TIME,
    val usePin: Boolean = false,
    val torMode: TorMode = TorMode.DISABLED,
    val proxyPort: Int = 9050,
    val killSwitch: MutableStateFlow<Boolean> = MutableStateFlow(false),
    var language: String? = null,
    val authWhitelist: List<String> = emptyList(),
    val autoCheckUpdates: Boolean = true,
    val updateCheckFrequency: UpdateCheckFrequency = UpdateCheckFrequency.DAILY,
    val updateChannel: UpdateChannel = UpdateChannel.STABLE,
    val startServiceOnBoot: Boolean = true,
    val privacyMode: Boolean = false,
    val rateLimitEnabled: Boolean = true,
    val rateLimitMaxPerWindow: Int = 5,
    val rateLimitWindowSeconds: Int = 30,
    val profileFetchInterval: ProfileFetchInterval = ProfileFetchInterval.FIFTEEN_MINUTES,
    val trustScoreEnabled: Boolean = false,
    val logRetention: RetentionPeriod = RetentionPeriod.SEVEN_DAYS,
    val historyRetention: RetentionPeriod = RetentionPeriod.THIRTY_DAYS,
    val sortApplicationsAlphabetically: Boolean = false,
    val loadAppIcons: Boolean = true,
    /**
     * Serve a local WebSocket relay for bunker (NIP-46) connections on the
     * loopback interface (`LocalBunkerRelayServer`); new bunker connections
     * also list it beside the default relays. Opt-in on Android (the desktop
     * runs it by default); never runs in the offline flavor.
     */
    val localBunkerServer: Boolean = false,
    /**
     * Port of the local relay; null = automatic (`LocalBunkerRelayServer.defaultPort`).
     * Only changeable while no bunker connection uses the relay: the saved
     * `bunker://` URIs would keep pointing at the old port.
     */
    val localBunkerPort: Int? = null,
) {
    val useProxy: Boolean get() = torMode != TorMode.DISABLED
}
