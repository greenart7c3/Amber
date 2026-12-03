package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

fun newTestAccount(scope: CoroutineScope): Account = Account(
    signer = NostrSignerInternal(KeyPair()),
    name = MutableStateFlow(""),
    picture = MutableStateFlow(""),
    signPolicy = 0,
    didBackup = false,
    scope = scope,
    keyAccessCheck = {},
)
