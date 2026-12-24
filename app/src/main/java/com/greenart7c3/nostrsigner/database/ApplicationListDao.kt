package com.greenart7c3.nostrsigner.database

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface ApplicationListDao {
    @Query("SELECT * FROM application where isConnected = 0")
    @Transaction
    suspend fun getAllNotConnectedRaw(): List<ApplicationWithPermissions>

    suspend fun getAllNotConnected(): List<ApplicationWithPermissions> = getAllNotConnectedRaw().map { it.decryptFromStorage() }

    @Query("SELECT DISTINCT relays FROM application")
    fun getAllRelayLists(): List<RelayListWrapper>

    @Query("SELECT `key`, name, relays, icon, lastUsed, signPolicy FROM application WHERE pubKey = :pubKey ORDER BY lastUsed DESC")
    fun getApplicationListItemsPaging(pubKey: String): PagingSource<Int, ApplicationListItem>

    @Query("SELECT `key`, name, relays, icon, lastUsed, signPolicy FROM application WHERE pubKey = :pubKey ORDER BY name COLLATE NOCASE ASC, lastUsed DESC")
    fun getApplicationListItemsPagingByName(pubKey: String): PagingSource<Int, ApplicationListItem>

    @Query("SELECT * FROM application WHERE pubKey = :pubKey AND localKey != ''")
    suspend fun getAllWithLocalKeyRaw(pubKey: String): List<ApplicationEntity>

    suspend fun getAllWithLocalKey(pubKey: String): List<ApplicationEntity> = getAllWithLocalKeyRaw(pubKey).map { it.decryptFromStorage() }

    @Query("SELECT `key` FROM application")
    fun getAllKeys(): List<String>

    @Query("SELECT `key`, `name` FROM application WHERE name <> ''")
    fun getApplicationKeyNames(): List<ApplicationKeyName>

    @Query("SELECT name, notifyOnAutoSign FROM application WHERE `key` = :key LIMIT 1")
    suspend fun getAutoSignInfo(key: String): ApplicationAutoSignInfo?

    @Query("SELECT EXISTS(SELECT 1 FROM application WHERE (relays <> '' OR localKey <> '' OR secret <> '') AND (deleteAfter <= 0 OR deleteAfter > :now))")
    suspend fun hasActiveRemoteApplications(now: Long): Boolean
}
