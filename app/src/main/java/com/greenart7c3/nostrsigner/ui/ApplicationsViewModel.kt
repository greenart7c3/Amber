package com.greenart7c3.nostrsigner.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationListItem
import kotlinx.coroutines.flow.Flow

class ApplicationsViewModel(
    private val accountRepository: AccountRepository,
) : ViewModel() {
    fun applications(npub: String, hexKey: String, sortAlphabetically: Boolean): Flow<PagingData<ApplicationListItem>> = Pager(
        PagingConfig(pageSize = 20, enablePlaceholders = false),
    ) {
        val dao = accountRepository.getDatabase(npub).applicationListDao()
        if (sortAlphabetically) dao.getApplicationListItemsPagingByName(hexKey) else dao.getApplicationListItemsPaging(hexKey)
    }.flow

    companion object {
        fun factory(accountRepository: AccountRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ApplicationsViewModel(accountRepository) }
        }
    }
}
