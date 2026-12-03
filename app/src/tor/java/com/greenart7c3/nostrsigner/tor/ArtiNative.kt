package com.greenart7c3.nostrsigner.tor

object ArtiNative {
    init {
        System.loadLibrary("amber_arti")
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
