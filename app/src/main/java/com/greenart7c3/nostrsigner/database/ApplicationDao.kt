package com.greenart7c3.nostrsigner.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.greenart7c3.nostrsigner.SecureCryptoHelper

@Dao
interface ApplicationDao {
    @Query("SELECT * FROM application where pubKey = :pubKey order by name")
    suspend fun getAllRaw(pubKey: String): List<ApplicationEntity>

    suspend fun getAll(pubKey: String): List<ApplicationEntity> = getAllRaw(pubKey).map { it.decryptFromStorage() }

    @Query("SELECT name FROM application WHERE `key` = :key LIMIT 1")
    suspend fun getAppName(key: String): String?

    @Query("SELECT * FROM application WHERE `key` = :key")
    @Transaction
    suspend fun getByKeyRaw(key: String): ApplicationWithPermissions?

    suspend fun getByKey(key: String): ApplicationWithPermissions? = getByKeyRaw(key)?.decryptFromStorage()

    @Query("SELECT * FROM application WHERE `key` = :key")
    @Transaction
    fun getByKeySyncRaw(key: String): ApplicationWithPermissions?

    fun getByKeySync(key: String): ApplicationWithPermissions? = getByKeySyncRaw(key)?.decryptFromStorage()

    @Query("SELECT * FROM application WHERE `name` = :name LIMIT 1")
    @Transaction
    suspend fun getByNameRaw(name: String): ApplicationWithPermissions?

    suspend fun getByName(name: String): ApplicationWithPermissions? = getByNameRaw(name)?.decryptFromStorage()

    @Query("SELECT * FROM application")
    suspend fun getAllApplicationsRaw(): List<ApplicationEntity>

    suspend fun getBySecret(secret: String): ApplicationWithPermissions? {
        val matchKey = getAllApplicationsRaw().firstOrNull { row ->
            if (row.secret.isEmpty()) {
                secret.isEmpty()
            } else {
                runCatching { SecureCryptoHelper.decryptBlocking(row.secret) }.getOrDefault(null) == secret
            }
        }?.key ?: return null
        return getByKey(matchKey)
    }
}

@Dao
interface PermissionWriteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    @Transaction
    suspend fun insertApplicationRaw(event: ApplicationEntity): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    @Transaction
    suspend fun insertPermissions2Raw(permissions: List<ApplicationPermissionsEntity>): List<Long>?

    @Query("SELECT `key` FROM application WHERE `key` IN (:keys)")
    suspend fun getExistingApplicationKeys(keys: List<String>): List<String>

    @Transaction
    suspend fun insertPermissions2(permissions: List<ApplicationPermissionsEntity>): List<Long>? {
        if (permissions.isEmpty()) return emptyList()
        val existingKeys = getExistingApplicationKeys(permissions.map { it.pkKey }.distinct()).toSet()
        val valid = permissions.filter { it.pkKey in existingKeys }
        if (valid.isEmpty()) return emptyList()
        return insertPermissions2Raw(valid)
    }

    @Transaction
    suspend fun insertPermissions(permissions: List<ApplicationPermissionsEntity>): List<Long>? {
        permissions.forEach {
            if (it.kind != null) {
                if (it.relay.isNotEmpty()) {
                    if (it.relay == "*") {
                        deletePermissionsForKind(it.pkKey, it.type, it.kind)
                    } else {
                        deletePermissions(it.pkKey, it.type, it.kind, it.relay)
                    }
                } else {
                    deletePermissions(it.pkKey, it.type, it.kind)
                }
            } else {
                deletePermissions(it.pkKey, it.type)
            }
        }
        return insertPermissions2(permissions)
    }

    @Transaction
    suspend fun insertApplicationWithPermissions(application: ApplicationWithPermissions) {
        deletePermissions(application.application.key)
        insertApplicationRaw(application.application.encryptForStorage())?.let {
            application.permissions.forEach {
                it.pkKey = application.application.key
            }

            insertPermissions(application.permissions)
        }
    }

    @Query("DELETE FROM applicationPermission WHERE pkKey = :key")
    @Transaction
    suspend fun deletePermissions(key: String)

    @Query("DELETE FROM applicationPermission WHERE pkKey = :key AND type = :type")
    @Transaction
    suspend fun deletePermissions(
        key: String,
        type: String,
    )

    @Query("DELETE FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind = :kind AND relay = ''")
    @Transaction
    suspend fun deletePermissions(
        key: String,
        type: String,
        kind: Int,
    )

    @Query("DELETE FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind = :kind AND relay = :relay")
    @Transaction
    suspend fun deletePermissions(
        key: String,
        type: String,
        kind: Int,
        relay: String,
    )

    @Query("DELETE FROM applicationPermission WHERE pkKey = :key AND type = :type AND kind = :kind")
    @Transaction
    suspend fun deletePermissionsForKind(
        key: String,
        type: String,
        kind: Int,
    )
}
