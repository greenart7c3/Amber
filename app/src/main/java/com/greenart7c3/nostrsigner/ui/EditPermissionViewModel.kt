package com.greenart7c3.nostrsigner.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PermissionGrant(
    val id: Int?,
    val type: String,
    val kind: Int?,
    val acceptable: Boolean,
    val rememberType: Int,
    val acceptUntil: Long,
    val rejectUntil: Long,
    val relay: String = "",
)

data class PermissionsApp(
    val key: String = "",
    val isConnected: Boolean = false,
    val relays: List<NormalizedRelayUrl> = emptyList(),
    val useSecret: Boolean = false,
    val secret: String = "",
    val localPubKey: String = "",
    val signPolicy: Int = SIGN_POLICY_MANUAL,
)

private fun ApplicationPermissionsEntity.toGrant() = PermissionGrant(id, type, kind, acceptable, rememberType, acceptUntil, rejectUntil, relay)

private fun PermissionGrant.toEntity(appKey: String) = ApplicationPermissionsEntity(id, appKey, type, kind, acceptable, rememberType, acceptUntil, rejectUntil, relay)

class EditPermissionViewModel(
    private val accountRepository: AccountRepository,
) : ViewModel() {
    suspend fun load(npub: String, key: String): Pair<List<PermissionGrant>, PermissionsApp>? = withContext(Dispatchers.IO) {
        val daos = accountRepository.daos(npub)
        daos.permissionMaintenanceDao.updateExpiredPermissions(TimeUtils.now())
        val grants = daos.permissionLookupDao.getAllByKey(key).sortedBy { "${it.type}-${it.kind}" }.map { it.toGrant() }
        val app = daos.applicationDao.getByKey(key)?.application ?: return@withContext null
        grants to PermissionsApp(app.key, app.isConnected, app.relays, app.useSecret, app.secret, app.localPubKey, app.signPolicy)
    }

    fun save(npub: String, appKey: String, grants: List<PermissionGrant>) {
        viewModelScope.launch(Dispatchers.IO) { accountRepository.daos(npub).permissionWriteDao.insertPermissions(grants.map { it.toEntity(appKey) }) }
    }

    fun updateSignPolicy(npub: String, appKey: String, signPolicy: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            accountRepository.daos(npub).permissionMaintenanceDao.updateSignPolicy(appKey, signPolicy)
        }
    }

    fun removeAll(npub: String, appKey: String, onDone: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val daos = accountRepository.daos(npub)
            daos.permissionMaintenanceDao.updateSignPolicy(appKey, SIGN_POLICY_MANUAL)
            daos.permissionWriteDao.deletePermissions(appKey)
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    companion object {
        fun factory(accountRepository: AccountRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { EditPermissionViewModel(accountRepository) }
        }
    }
}
