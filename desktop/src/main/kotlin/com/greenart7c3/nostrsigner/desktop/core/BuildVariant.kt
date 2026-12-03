package com.greenart7c3.nostrsigner.desktop.core

object BuildVariant {
    val isDebug: Boolean = System.getProperty("amber.debug").toBoolean()

    val appName: String = if (isDebug) "Amber Debug" else "Amber"

    val suffix: String = if (isDebug) "-debug" else ""

    val version: String = System.getProperty("amber.version") ?: "dev"
}
