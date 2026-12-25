package com.greenart7c3.nostrsigner.ui.components

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.service.CallerCertResolver
import com.greenart7c3.nostrsigner.service.CallerCertVerifier
import com.greenart7c3.nostrsigner.service.CertVerificationResult
import com.greenart7c3.nostrsigner.service.intentPermission
import com.greenart7c3.nostrsigner.service.isRemembered
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LoadedIntentApplication(
    val intentData: IntentData,
    private val application: ApplicationWithPermissions?,
    val npub: String = "",
    val certificateMismatch: Boolean = false,
    val certificateUnverifiable: Boolean = false,
) {
    val name: String? get() = application?.application?.name

    fun remembered(key: String, relayUrl: String? = null): Boolean? {
        if (certificateMismatch || certificateUnverifiable) return null
        return isRemembered(application?.application?.signPolicy, intentPermission(application, key, intentData, relayUrl))
    }
}

class IntentSingleEventViewModel(
    private val accountRepository: AccountRepository,
    private val appContext: Context? = null,
    private val callerCertResolver: CallerCertResolver = CallerCertVerifier,
) : ViewModel() {
    private val _loaded = MutableStateFlow<LoadedIntentApplication?>(null)
    val loaded: StateFlow<LoadedIntentApplication?> = _loaded.asStateFlow()

    @Suppress("NoComments")
    fun load(intentData: IntentData, npub: String, packageName: String?) {
        // Browser deep-links (nostrsigner://) arrive with no calling package; force always-ask so sites don't share one grant.
        if (packageName == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val daos = accountRepository.daos(npub)
            val saved = daos.applicationDao.getByKey(packageName)
            val verification = if (saved != null && appContext != null) {
                val installed = callerCertResolver.resolveInstalledSigners(appContext, packageName)
                CallerCertVerifier.verifyPin(saved.application.signingCertHash, installed)
            } else {
                CertVerificationResult.NotPinned
            }
            when (verification) {
                is CertVerificationResult.Unpinned -> daos.permissionMaintenanceDao.updateSigningCertHash(packageName, verification.newPin)
                is CertVerificationResult.Rotated -> daos.permissionMaintenanceDao.updateSigningCertHash(packageName, verification.newPin)
                else -> Unit
            }
            _loaded.value = LoadedIntentApplication(
                intentData = intentData,
                application = saved,
                npub = npub,
                certificateMismatch = verification is CertVerificationResult.Mismatch,
                certificateUnverifiable = verification is CertVerificationResult.Unverifiable,
            )
        }
    }

    companion object {
        fun factory(
            accountRepository: AccountRepository,
            appContext: Context,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { IntentSingleEventViewModel(accountRepository, appContext) }
        }
    }
}
