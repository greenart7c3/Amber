package com.greenart7c3.nostrsigner.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface PermissionLookupDao {
    @Query("SELECT signPolicy FROM application WHERE `key` = :key")
    fun getSignPolicy(key: String): Int?

    @Query("SELECT signingCertHash FROM application WHERE `key` = :key LIMIT 1")
    fun getSigningCertHash(key: String): String?

    @Query("SELECT deleteAfter FROM application WHERE `key` = :key LIMIT 1")
    fun getDeleteAfter(key: String): Long?

    @Query("SELECT * FROM applicationPermission WHERE pkKey = :key")
    suspend fun getAllByKey(key: String): List<ApplicationPermissionsEntity>

    @Query("SELECT * FROM applicationPermission WHERE acceptable = 0 AND rejectUntil = 0")
    @Transaction
    fun getAllRejectedPermissions(): List<ApplicationPermissionsEntity>

    @Query("SELECT * FROM applicationPermission WHERE acceptable = 1 AND acceptUntil = 0")
    @Transaction
    fun getAllAcceptedPermissions(): List<ApplicationPermissionsEntity>

    @Query("SELECT * FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind = :kind AND relay = ''")
    fun getPermission(
        key: String,
        type: String,
        kind: Int?,
    ): ApplicationPermissionsEntity?

    @Query("SELECT * FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind IS NULL AND relay = '' ORDER BY acceptable ASC, id DESC LIMIT 1")
    fun getPermission(
        key: String,
        type: String,
    ): ApplicationPermissionsEntity?

    @Query("SELECT * FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind IS NULL AND relay = '' LIMIT 1")
    fun getPermissionAllKinds(
        key: String,
        type: String,
    ): ApplicationPermissionsEntity?

    @Query("SELECT * FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind = :kind AND relay = :relay LIMIT 1")
    fun getPermissionForRelay(
        key: String,
        type: String,
        kind: Int,
        relay: String,
    ): ApplicationPermissionsEntity?

    @Query("SELECT * FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind = :kind AND (relay = '*' OR relay = '' OR relay IS NULL) ORDER BY acceptable ASC, id DESC LIMIT 1")
    fun getWildcardRelayPermission(
        key: String,
        type: String,
        kind: Int,
    ): ApplicationPermissionsEntity?
}
