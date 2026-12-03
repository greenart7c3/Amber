package com.greenart7c3.nostrsigner.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.greenart7c3.nostrsigner.common.activeDecision

@Entity(
    tableName = "applicationPermission",
    foreignKeys = [
        ForeignKey(
            entity = ApplicationEntity::class,
            childColumns = ["pkKey"],
            parentColumns = ["key"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(
            value = ["pkKey"],
            name = "permissions_by_pk_key",
        ),
        Index(
            value = ["pkKey", "type", "kind", "relay"],
            name = "permissions_unique",
            unique = true,
        ),
    ],
)
data class ApplicationPermissionsEntity(
    @PrimaryKey
    val id: Int?,
    var pkKey: String,
    val type: String,
    val kind: Int?,
    var acceptable: Boolean,
    val rememberType: Int,
    var acceptUntil: Long,
    var rejectUntil: Long,
    val relay: String = "",
) {
    fun activeDecision(now: Long): Boolean? = activeDecision(acceptable, acceptUntil, rejectUntil, now)
}

fun isAllRelaysGrant(relay: String?): Boolean = com.greenart7c3.nostrsigner.common.isAllRelaysGrant(relay)
