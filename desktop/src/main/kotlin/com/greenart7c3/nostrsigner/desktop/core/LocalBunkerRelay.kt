package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer

internal const val COLD_START_LOCKED_REJECTION = "restricted: signer is locked"

object LocalBunkerRelay : LocalRelayServer(
    logger = object : LocalRelayServer.Logger {
        override fun d(message: String) = AmberLogger.d(LocalRelayServer.TAG, message)

        override fun i(message: String) = AmberLogger.i(LocalRelayServer.TAG, message)

        override fun e(message: String, throwable: Throwable?) = AmberLogger.e(LocalRelayServer.TAG, message, throwable)
    },
    approvedSenders = { BunkerRelays.approvedRelaySenders() },
    eventRejectionReason = {
        if (PassphraseLock.isLocked() && !LockedConnectionIndex.hasEntries()) {
            COLD_START_LOCKED_REJECTION
        } else {
            null
        }
    },
)
