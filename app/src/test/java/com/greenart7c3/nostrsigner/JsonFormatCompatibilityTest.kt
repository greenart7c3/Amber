package com.greenart7c3.nostrsigner

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.backup.AccountExportData
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.BackupPermission
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.models.Result
import com.greenart7c3.nostrsigner.service.ApplicationBackupPayloads
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class JsonFormatCompatibilityTest {
    private val export = AccountExportData(
        version = "1.0",
        exportDate = 1700000000,
        npub = "npub1x",
        name = "Name \"q\" ü",
        nsec = "nsec1y",
        seedWords = "a b c",
        signPolicy = 2,
        picture = null,
        didBackup = true,
    )
    private val exportJson =
        """{"version":"1.0","exportDate":1700000000,"npub":"npub1x","name":"Name \"q\" ü","nsec":"nsec1y","seedWords":"a b c","signPolicy":2,"picture":null,"didBackup":true}"""

    private val backup = BackupPayload(
        version = 1,
        timestamp = 1700000001,
        applications = listOf(
            BackupApplication(
                key = "k",
                name = "n",
                relays = listOf("wss://r/"),
                url = "u",
                icon = "i",
                description = "d",
                pubKey = "pk",
                isConnected = true,
                secret = "s",
                useSecret = false,
                signPolicy = 1,
                closeApplication = true,
                deleteAfter = 5,
                lastUsed = 6,
                localKey = "lk",
                notifyOnAutoSign = false,
                permissions = listOf(
                    BackupPermission("sign_event", 1, true, 4, 7, 8, "wss://x/"),
                    BackupPermission("nip44_decrypt", null, false, 1, 0, 0),
                ),
            ),
        ),
    )
    private val backupJson =
        """{"v":1,"ts":1700000001,"applications":[{"key":"k","name":"n","relays":["wss://r/"],"url":"u","icon":"i","description":"d","pubKey":"pk","isConnected":true,"secret":"s","useSecret":false,"signPolicy":1,"closeApplication":true,"deleteAfter":5,"lastUsed":6,"localKey":"lk","notifyOnAutoSign":false,"permissions":[{"type":"sign_event","kind":1,"acceptable":true,"rememberType":4,"acceptUntil":7,"rejectUntil":8,"relay":"wss://x/"},{"type":"nip44_decrypt","kind":null,"acceptable":false,"rememberType":1,"acceptUntil":0,"rejectUntil":0,"relay":""}]}]}"""

    @Test
    fun anAccountExportIsWrittenAndReadAsBefore() {
        assertEquals(exportJson, AccountExportData.toJson(export))
        assertEquals(export, AccountExportData.fromJson(exportJson))
    }

    @Test
    fun anExportWithoutAPictureFieldStillReads() {
        val withoutPicture = exportJson.replace(""""picture":null,""", "")
        assertEquals(export, AccountExportData.fromJson(withoutPicture))
    }

    @Test
    fun anExportWithEmbeddedApplicationsWritesAndReadsBackwardsCompatibly() {
        val withApps = export.copy(applications = "encrypted-apps-payload")
        val expectedWithApps = exportJson.removeSuffix("}") + ""","applications":"encrypted-apps-payload"}"""
        assertEquals(expectedWithApps, AccountExportData.toJson(withApps))
        assertEquals(withApps, AccountExportData.fromJson(expectedWithApps))
    }

    @Test
    fun anApplicationBackupIsWrittenAndReadAsBefore() {
        assertEquals(backupJson, ApplicationBackupPayloads.toJson(backup))
        assertEquals(backup, ApplicationBackupPayloads.fromJson(backupJson))
    }

    @Test
    fun aBackupFromABuildBeforeRelayAndLocalKeyStillReads() {
        val older = backupJson
            .replace(""","localKey":"lk"""", "")
            .replace(""","notifyOnAutoSign":false""", "")
            .replace(""","relay":"wss://x/"""", "")
            .replace(""","relay":"""""", "")
        val restored = ApplicationBackupPayloads.fromJson(older).applications.single()
        assertEquals("", restored.localKey)
        assertEquals(true, restored.notifyOnAutoSign)
        assertEquals(listOf("", ""), restored.permissions.map { it.relay })
    }

    @Test
    fun multiRequestResultsKeepTheirFieldOrderAndNulls() {
        val results = listOf(Result("com.app", "sig", "res", null, "id1"), Result(null, null, null, true, "id2"))
        assertEquals(
            """[{"package":"com.app","signature":"sig","result":"res","rejected":null,"id":"id1"},{"package":null,"signature":null,"result":null,"rejected":true,"id":"id2"}]""",
            AmberJson.encode(results),
        )
    }

    @Test
    fun requestedPermissionsOmitAMissingKind() {
        assertEquals(
            """[{"type":"sign_event","kind":22242},{"type":"nip04_encrypt"}]""",
            Permission.listToJson(listOf(Permission("sign_event", 22242), Permission("nip04_encrypt", null))),
        )
    }

    @Test
    fun anEventToSignIsReadAsBefore() {
        val event = AmberEvent.fromJson("""{"id":"id","pubkey":"pk","created_at":3,"kind":1,"tags":[["p","x"]],"content":"c \"q\" ü\n","sig":"sig"}""")
        assertEquals("id", event.id)
        assertEquals("pk", event.pubKey)
        assertEquals(3L, event.createdAt)
        assertEquals(1, event.kind)
        assertArrayEquals(arrayOf(arrayOf("p", "x")), event.tags)
        assertEquals("c \"q\" ü\n", event.content)
        assertEquals("sig", event.sig)
    }

    @Test
    fun anUnsignedEventFromAnAppGetsTheSameLenientDefaults() {
        val event = AmberEvent.fromJson("""{"kind":"7","tags":[["e",null,5]],"content":null,"extra":true}""")
        assertEquals("", event.id)
        assertEquals("", event.pubKey)
        assertEquals(7, event.kind)
        assertArrayEquals(arrayOf(arrayOf("e", "", "5")), event.tags)
        assertEquals("null", event.content)
        assertEquals("", event.sig)
    }
}
