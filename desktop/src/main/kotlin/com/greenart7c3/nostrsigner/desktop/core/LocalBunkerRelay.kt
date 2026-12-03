package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer

object LocalBunkerRelay : LocalRelayServer(
    logger = object : LocalRelayServer.Logger {
        override fun d(message: String) = AmberLogger.d(LocalRelayServer.TAG, message)

        override fun i(message: String) = AmberLogger.i(LocalRelayServer.TAG, message)

        override fun e(message: String, throwable: Throwable?) = AmberLogger.e(LocalRelayServer.TAG, message, throwable)
    },
    approvedSenders = { BunkerRelays.approvedRelaySenders() },
)
