package com.greenart7c3.nostrsigner.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface PermissionMaintenanceDao {
    @Query(
        "UPDATE applicationPermission SET acceptUntil = 0, rejectUntil = 0, rememberType = 0 " +
            "WHERE rememberType <> 4 " +
            "AND NOT (acceptable = 1 AND acceptUntil > :time) " +
            "AND NOT (acceptable = 0 AND rejectUntil > :time) " +
            "AND (acceptUntil <> 0 OR rejectUntil <> 0 OR rememberType <> 0)",
    )
    fun updateExpiredPermissions(time: Long): Int

    @Query("DELETE FROM application WHERE deleteAfter < :time AND deleteAfter > 0")
    @Transaction
    suspend fun deleteOldApplications(time: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    @Transaction
    suspend fun insertPermissionsRaw(permissions: List<ApplicationPermissionsEntity>): List<Long>?

    @Delete
    @Transaction
    suspend fun deletePermission(permission: ApplicationPermissionsEntity)

    @Query("UPDATE application SET signPolicy = :signPolicy WHERE `key` = :key")
    @Transaction
    suspend fun updateSignPolicy(key: String, signPolicy: Int)

    @Query("UPDATE application SET signingCertHash = :signingCertHash WHERE `key` = :key")
    @Transaction
    fun updateSigningCertHash(key: String, signingCertHash: String)
}
