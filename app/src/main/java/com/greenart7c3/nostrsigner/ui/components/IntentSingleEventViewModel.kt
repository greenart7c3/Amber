package com.greenart7c3.nostrsigner.ui.components

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.service.intentPermission
import com.greenart7c3.nostrsigner.service.isRemembered
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LoadedIntentApplication(val intentData: IntentData, private val application: ApplicationWithPermissions?) {
    val name: String? get() = application?.application?.name

    fun remembered(key: String, relayUrl: String? = null): Boolean? = isRemembered(application?.application?.signPolicy, intentPermission(application, key, intentData, relayUrl))
}

class IntentSingleEventViewModel(
    private val accountRepository: AccountRepository,
) : ViewModel() {
    private val _loaded = MutableStateFlow<LoadedIntentApplication?>(null)
    val loaded: StateFlow<LoadedIntentApplication?> = _loaded.asStateFlow()

    @Suppress("NoComments")
    fun load(intentData: IntentData, npub: String, packageName: String?) {
        // Browser deep-links (nostrsigner://) arrive with no calling package; force always-ask so sites don't share one grant.
        if (packageName == null) return
        viewModelScope.launch(Dispatchers.IO) {
            _loaded.value = LoadedIntentApplication(intentData, accountRepository.daos(npub).applicationDao.getByKey(packageName))
        }
    }

    companion object {
        fun factory(accountRepository: AccountRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { IntentSingleEventViewModel(accountRepository) }
        }
    }
}
