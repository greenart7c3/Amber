package com.greenart7c3.nostrsigner.cli

import java.util.Properties

object BuildInfo {
    val version: String = Properties().apply {
        BuildInfo::class.java.getResourceAsStream("/amber-cli.properties")?.use { load(it) }
    }.getProperty("version", "dev")

    val userAgent: String = "amber-cli/$version"
}
