package com.greenart7c3.nostrsigner.desktop.core

enum class InitialWindowMode {
    SHOWN,
    HIDDEN_TO_TRAY,
    MINIMIZED,
}

object StartupWindow {
    const val MINIMIZED_ARG = "--minimized"

    fun hasMinimizedArg(args: Array<String>): Boolean = args.any { it == MINIMIZED_ARG }

    fun resolveInitialMode(
        startMinimized: Boolean,
        hasLaunchUri: Boolean,
        needsPassphraseSetup: Boolean,
        canHideToTray: Boolean,
    ): InitialWindowMode = when {
        hasLaunchUri -> InitialWindowMode.SHOWN
        needsPassphraseSetup -> InitialWindowMode.SHOWN
        !startMinimized -> InitialWindowMode.SHOWN
        canHideToTray -> InitialWindowMode.HIDDEN_TO_TRAY
        else -> InitialWindowMode.MINIMIZED
    }

    fun shouldAskRunningInstanceToShow(
        launchUri: String?,
        minimizedArg: Boolean,
    ): Boolean = launchUri == null && !minimizedArg
}
