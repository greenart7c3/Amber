package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.AutoSignFilterMode
import com.greenart7c3.nostrsigner.common.AutoSignNotificationConfig
import com.greenart7c3.nostrsigner.common.SignerType
import org.junit.Assert.assertEquals
import org.junit.Test

class StoredFormatCompatibilityTest {
    private val fullSettings = DesktopSettings(
        defaultRelays = listOf("wss://a.example/"),
        currentAccount = "npub1x",
        darkTheme = true,
        autoLockMinutes = 5,
        closeToTray = false,
        showNotifications = false,
        startOnBoot = true,
        language = "pt",
        windowWidth = 800,
        windowHeight = 600,
        windowMaximized = true,
        torMode = TorMode.EXTERNAL,
        proxyPort = 9150,
        defaultProfileRelays = listOf("wss://p.example/"),
        fetchProfiles = false,
        sortApplicationsAlphabetically = true,
        localBunkerServer = false,
        localBunkerPort = 7000,
        authWhitelist = listOf("relay.example"),
        autoSignNotifications = AutoSignNotificationConfig(
            enabled = true,
            mode = AutoSignFilterMode.ONLY_SELECTED,
            kinds = setOf(1, 3),
            nonEventTypes = setOf(SignerType.SIGN_PSBT, SignerType.NIP44_ENCRYPT),
        ),
        startMinimized = true,
        trayIcon = TrayIcon.WHITE,
    )

    private val apps = listOf(
        AppWithPermissions(
            app = AppRecord(
                key = "k",
                name = "n",
                relays = listOf("wss://r/"),
                url = "https://u",
                icon = "i",
                description = "d",
                pubKey = "pk",
                isConnected = true,
                secret = "s",
                useSecret = true,
                signPolicy = 1,
                deleteAfter = 99,
                lastUsed = 98,
                localKey = "lk",
                transport = TRANSPORT_SOCKET,
                socketSecretHash = "h",
                notifyOnAutoSign = false,
            ),
            permissions = mutableListOf(
                AppPermissionRecord("sign_event", 1, true, 4, 0, 0, "wss://x/"),
                AppPermissionRecord("nip44_encrypt", null, false, 1, 5, 6),
            ),
        ),
    )

    private val accounts = listOf(
        AccountRecord(
            npub = "npub1x",
            name = "Name \"quoted\" ü",
            encryptedPrivKey = "enc",
            encryptedSeedWords = "seed",
            signPolicy = 2,
            didBackup = false,
            picture = "https://pic",
            lastMetadataUpdate = 11,
            lastProfileCheck = 12,
            userRelays = listOf("wss://u/"),
            userRelaysCreatedAt = 13,
            metadataCreatedAt = 14,
        ),
    )

    @Test
    fun settingsWrittenByTheJacksonBuildReadBackTheSame() {
        val written =
            """{"defaultRelays":["wss://a.example/"],"currentAccount":"npub1x","darkTheme":true,"autoLockMinutes":5,"closeToTray":false,"showNotifications":false,"startOnBoot":true,"language":"pt","windowWidth":800,"windowHeight":600,"windowMaximized":true,"torMode":"EXTERNAL","proxyPort":9150,"defaultProfileRelays":["wss://p.example/"],"fetchProfiles":false,"sortApplicationsAlphabetically":true,"localBunkerServer":false,"localBunkerPort":7000,"authWhitelist":["relay.example"],"autoSignNotifications":{"enabled":true,"mode":"ONLY_SELECTED","kinds":[1,3],"nonEventTypes":["SIGN_PSBT","NIP44_ENCRYPT"]},"startMinimized":true,"trayIcon":"WHITE"}"""
        assertEquals(fullSettings, AmberJson.decode<DesktopSettings>(written))
        assertEquals(written, AmberJson.encode(fullSettings))
    }

    @Test
    fun defaultSettingsWriteEveryKeyLikeBefore() {
        val written =
            """{"defaultRelays":["wss://bucket.coracle.social/","wss://nrs.primal.net/","wss://relay.nip46.com/"],"currentAccount":"","darkTheme":null,"autoLockMinutes":60,"closeToTray":true,"showNotifications":true,"startOnBoot":false,"language":null,"windowWidth":null,"windowHeight":null,"windowMaximized":false,"torMode":"DISABLED","proxyPort":9050,"defaultProfileRelays":["wss://purplepag.es/","wss://user.kindpag.es/","wss://profiles.nostr1.com/","wss://directory.yabu.me/","wss://indexer.coracle.social/"],"fetchProfiles":true,"sortApplicationsAlphabetically":false,"localBunkerServer":true,"localBunkerPort":null,"authWhitelist":[],"autoSignNotifications":{"enabled":false,"mode":"ALL_EXCEPT_MUTED","kinds":[],"nonEventTypes":["SIGN_PSBT"]},"startMinimized":false,"trayIcon":"DEFAULT"}"""
        assertEquals(written, AmberJson.encode(DesktopSettings()))
        assertEquals(DesktopSettings(), AmberJson.decode<DesktopSettings>(written))
    }

    @Test
    fun aSettingsFileFromAnOlderBuildFillsInNewKeys() {
        assertEquals(DesktopSettings(currentAccount = "npub1x"), AmberJson.decode<DesktopSettings>("""{"currentAccount":"npub1x","removedSetting":1}"""))
    }

    @Test
    fun aSettingsFileWithoutStartMinimizedDefaultsToFalse() {
        val legacy =
            """{"defaultRelays":["wss://a.example/"],"currentAccount":"npub1x","darkTheme":true,"autoLockMinutes":5,"closeToTray":false,"showNotifications":false,"startOnBoot":true,"language":"pt","windowWidth":800,"windowHeight":600,"windowMaximized":true,"torMode":"EXTERNAL","proxyPort":9150,"defaultProfileRelays":["wss://p.example/"],"fetchProfiles":false,"sortApplicationsAlphabetically":true,"localBunkerServer":false,"localBunkerPort":7000,"authWhitelist":["relay.example"],"autoSignNotifications":{"enabled":true,"mode":"ONLY_SELECTED","kinds":[1,3],"nonEventTypes":["SIGN_PSBT","NIP44_ENCRYPT"]}}"""
        assertEquals(fullSettings.copy(startMinimized = false, trayIcon = TrayIcon.DEFAULT), AmberJson.decode<DesktopSettings>(legacy))
    }

    @Test
    fun aSettingsFileWithoutTrayIconDefaultsToDefault() {
        val legacy =
            """{"defaultRelays":["wss://a.example/"],"currentAccount":"npub1x","darkTheme":true,"autoLockMinutes":5,"closeToTray":false,"showNotifications":false,"startOnBoot":true,"language":"pt","windowWidth":800,"windowHeight":600,"windowMaximized":true,"torMode":"EXTERNAL","proxyPort":9150,"defaultProfileRelays":["wss://p.example/"],"fetchProfiles":false,"sortApplicationsAlphabetically":true,"localBunkerServer":false,"localBunkerPort":7000,"authWhitelist":["relay.example"],"autoSignNotifications":{"enabled":true,"mode":"ONLY_SELECTED","kinds":[1,3],"nonEventTypes":["SIGN_PSBT","NIP44_ENCRYPT"]},"startMinimized":true}"""
        assertEquals(fullSettings.copy(trayIcon = TrayIcon.DEFAULT), AmberJson.decode<DesktopSettings>(legacy))
    }

    @Test
    fun connectionsWrittenByTheJacksonBuildReadBackTheSame() {
        val written =
            """[{"app":{"key":"k","name":"n","relays":["wss://r/"],"url":"https://u","icon":"i","description":"d","pubKey":"pk","isConnected":true,"secret":"s","useSecret":true,"signPolicy":1,"deleteAfter":99,"lastUsed":98,"localKey":"lk","transport":"socket","socketSecretHash":"h","notifyOnAutoSign":false},"permissions":[{"type":"sign_event","kind":1,"acceptable":true,"rememberType":4,"acceptUntil":0,"rejectUntil":0,"relay":"wss://x/"},{"type":"nip44_encrypt","kind":null,"acceptable":false,"rememberType":1,"acceptUntil":5,"rejectUntil":6,"relay":""}]}]"""
        assertEquals(apps, AmberJson.decode<List<AppWithPermissions>>(written))
        assertEquals(written, AmberJson.encode(apps))
    }

    @Test
    fun aConnectionFromAnOlderBuildDefaultsNotifyOnAutoSignToTrue() {
        val legacy =
            """[{"app":{"key":"k","name":"n","relays":["wss://r/"],"url":"https://u","icon":"i","description":"d","pubKey":"pk","isConnected":true,"secret":"s","useSecret":true,"signPolicy":1,"deleteAfter":99,"lastUsed":98,"localKey":"lk","transport":"socket","socketSecretHash":"h"},"permissions":[]}]"""
        val decoded = AmberJson.decode<List<AppWithPermissions>>(legacy)
        assertEquals(true, decoded.single().app.notifyOnAutoSign)
    }

    @Test
    fun accountsHistoryAndLogsWrittenByTheJacksonBuildReadBackTheSame() {
        val accountsJson =
            """[{"npub":"npub1x","name":"Name \"quoted\" ü","encryptedPrivKey":"enc","encryptedSeedWords":"seed","signPolicy":2,"didBackup":false,"picture":"https://pic","lastMetadataUpdate":11,"lastProfileCheck":12,"userRelays":["wss://u/"],"userRelaysCreatedAt":13,"metadataCreatedAt":14}]"""
        assertEquals(accounts, AmberJson.decode<List<AccountRecord>>(accountsJson))
        assertEquals(accountsJson, AmberJson.encode(accounts))

        val historyJson = """[{"appKey":"k","type":"sign_event","kind":null,"time":7,"accepted":true}]"""
        assertEquals(listOf(HistoryRecord("k", "sign_event", null, 7, true)), AmberJson.decode<List<HistoryRecord>>(historyJson))
        assertEquals(historyJson, AmberJson.encode(listOf(HistoryRecord("k", "sign_event", null, 7, true))))

        val logsJson = """[{"url":"wss://r/","type":"connect","message":"msg","time":8}]"""
        assertEquals(listOf(LogRecord("wss://r/", "connect", "msg", 8)), AmberJson.decode<List<LogRecord>>(logsJson))
    }

    @Test
    fun aPrettyPrintedJacksonFileStillReads() {
        val pretty = "[ {\n  \"appKey\" : \"k\",\n  \"type\" : \"sign_event\",\n  \"kind\" : null,\n  \"time\" : 7,\n  \"accepted\" : true\n} ]"
        assertEquals(listOf(HistoryRecord("k", "sign_event", null, 7, true)), AmberJson.decode<List<HistoryRecord>>(pretty))
    }

    @Test
    fun windowsHelloKeyBlobV1FormatStaysStable() {
        val blob = WindowsHelloKeyWrap.HelloKeyBlob(
            version = 1,
            keyId = "amber-hello-abc",
            wrappedKey = "d3JhcHBlZA==",
            iv = "aXZieXRlcw==",
            cipherText = "Y2lwaGVy",
        )
        val json = """{"version":1,"keyId":"amber-hello-abc","wrappedKey":"d3JhcHBlZA==","iv":"aXZieXRlcw==","cipherText":"Y2lwaGVy"}"""
        assertEquals(json, AmberJson.encode(blob))
        assertEquals(blob, AmberJson.decode<WindowsHelloKeyWrap.HelloKeyBlob>(json))
    }
}
