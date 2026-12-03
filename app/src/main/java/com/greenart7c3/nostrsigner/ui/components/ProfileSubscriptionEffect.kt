package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalInspectionMode
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.ui.LocalAppScope
import com.greenart7c3.nostrsigner.ui.LocalProfileSubscription
import kotlinx.coroutines.launch

@Composable
fun ProfileSubscriptionEffect(account: Account) {
    if (LocalInspectionMode.current) return
    val sub = LocalProfileSubscription.current
    val appScope = LocalAppScope.current
    LaunchedEffect(account.hexKey) {
        appScope.launch { sub.updateFilter(account) }
    }
}
