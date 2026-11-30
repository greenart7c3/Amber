package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalInspectionMode
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.ui.LocalAppScope
import com.greenart7c3.nostrsigner.ui.LocalProfileSubscription
import kotlinx.coroutines.launch

/**
 * Asks for [account]'s profile metadata from whichever composable is displaying it. The
 * throttled, one-shot fetch is batched with the other accounts on screen and runs to its
 * end even when the composable leaves composition, so closing the account list does not
 * cancel it. Does nothing in previews: the preview renderer has no Application.
 */
@Composable
fun ProfileSubscriptionEffect(account: Account) {
    if (LocalInspectionMode.current) return
    val sub = LocalProfileSubscription.current
    val appScope = LocalAppScope.current
    LaunchedEffect(account.hexKey) {
        appScope.launch { sub.updateFilter(account) }
    }
}
