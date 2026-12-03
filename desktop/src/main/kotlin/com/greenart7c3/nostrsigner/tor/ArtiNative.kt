package com.greenart7c3.nostrsigner.tor

import java.io.File

object ArtiNative {
    init {
        val name = System.mapLibraryName("amber_arti")
        val bundled = System.getProperty("compose.application.resources.dir")?.let { File(it, name) }
        if (bundled != null && bundled.isFile) {
            System.load(bundled.absolutePath)
        } else {
            System.loadLibrary("amber_arti")
        }
    }

    external fun getVersion(): String

    external fun setLogCallback(callback: ArtiLogCallback)

    external fun initialize(dataDir: String): Int

    external fun isBootstrapped(): Int

    external fun bootstrapProgressPermille(): Int

    external fun startSocksProxy(port: Int, username: String, password: String): Int

    external fun stopSocksProxy(): Int

    external fun destroy(): Int
}

fun interface ArtiLogCallback {
    fun onLogLine(line: String)
}
