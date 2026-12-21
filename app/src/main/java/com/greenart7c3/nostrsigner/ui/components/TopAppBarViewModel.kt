package com.greenart7c3.nostrsigner.ui.components

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.data.AccountRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SavedAppName(val name: String, val key: String)

class TopAppBarViewModel(
    private val accountRepository: AccountRepository,
) : ViewModel() {
    suspend fun savedApp(npub: String, key: String): SavedAppName? = withContext(Dispatchers.IO) {
        accountRepository.daos(npub).applicationDao.getByKey(key)?.application?.let { SavedAppName(sanitizeAppName(it.name), it.key) }
    }

    companion object {
        fun factory(accountRepository: AccountRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { TopAppBarViewModel(accountRepository) }
        }
    }
}
