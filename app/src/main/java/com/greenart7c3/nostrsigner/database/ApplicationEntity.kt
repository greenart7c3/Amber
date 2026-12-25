package com.greenart7c3.nostrsigner.database

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import androidx.room.TypeConverter
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.common.localPubKeyFromPrivKey
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlin.collections.joinToString

@Entity(
    tableName = "application",
    indices = [
        Index(
            value = ["key"],
            name = "index_key",
            unique = true,
        ),
        Index(
            value = ["name"],
            name = "index_name",
            unique = false,
        ),
    ],
)
data class ApplicationEntity(
    @PrimaryKey(autoGenerate = false)
    val key: String,
    val name: String,
    val relays: List<NormalizedRelayUrl>,
    val url: String,
    val icon: String,
    val description: String,
    val pubKey: String,
    var isConnected: Boolean,
    val secret: String,
    val useSecret: Boolean,
    var signPolicy: Int,
    var closeApplication: Boolean,
    var deleteAfter: Long,
    val lastUsed: Long,
    val localKey: String = "",
    val notifyOnAutoSign: Boolean = true,
    val signingCertHash: String = "",
) {
    val localPubKey: String get() = if (localKey.isNotEmpty()) localPubKeyFromPrivKey(localKey) else ""

    fun isExpired(now: Long = TimeUtils.now()): Boolean = deleteAfter in 1..now

    companion object {
        fun empty() = ApplicationEntity(
            key = "",
            name = "",
            relays = emptyList(),
            url = "",
            icon = "",
            description = "",
            pubKey = "",
            isConnected = false,
            secret = "",
            useSecret = false,
            signPolicy = 0,
            closeApplication = true,
            deleteAfter = 0L,
            lastUsed = 0L,
            localKey = "",
        )
    }

    fun shouldShowRelays(): Boolean = secret.isNotEmpty() || relays.isNotEmpty()
}

data class ApplicationWithPermissions(
    @Embedded val application: ApplicationEntity,
    @Relation(
        parentColumn = "key",
        entityColumn = "pkKey",
    )
    val permissions: MutableList<ApplicationPermissionsEntity>,
)

class Converters {
    @TypeConverter
    fun fromString(stringListString: String): List<NormalizedRelayUrl> {
        if (stringListString.isBlank()) {
            return emptyList()
        }
        return stringListString.split(",").mapNotNull {
            normalizeAsciiRelayUrlOrNull(it)
        }
    }

    @TypeConverter
    fun toString(relays: List<NormalizedRelayUrl>): String = relays.joinToString(separator = ",") {
        it.url
    }
}

data class RelayListWrapper(
    val relays: List<NormalizedRelayUrl>,
)

data class ApplicationKeyName(
    val key: String,
    val name: String,
)

data class ApplicationListItem(
    val key: String,
    val name: String,
    val relays: List<NormalizedRelayUrl>,
    val icon: String,
    val lastUsed: Long,
    val signPolicy: Int = SIGN_POLICY_MANUAL,
)

data class ApplicationAutoSignInfo(
    val name: String,
    val notifyOnAutoSign: Boolean,
)
