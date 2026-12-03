package com.greenart7c3.nostrsigner.service

import android.content.Context
import java.io.File

object SharedFiles {
    private const val SHARE_DIR = "share"
    private const val UPDATES_DIR = "updates"

    fun freshShareDir(context: Context): File = freshShareDir(context.cacheDir)

    fun updatesDir(context: Context): File = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }

    fun cleanUp(context: Context) = cleanUp(context.cacheDir)

    internal fun freshShareDir(cacheDir: File): File = File(cacheDir, SHARE_DIR).apply {
        deleteRecursively()
        mkdirs()
    }

    internal fun cleanUp(cacheDir: File) {
        File(cacheDir, SHARE_DIR).deleteRecursively()
        deleteSharesEarlierVersionsWroteToTheServedCacheRoot(cacheDir)
    }

    private fun deleteSharesEarlierVersionsWroteToTheServedCacheRoot(cacheDir: File) {
        cacheDir.listFiles()?.filter { file ->
            file.isFile && (file.name.endsWith(".ncryptsec") || file.name == "amber-logs.txt" || (file.name.startsWith("amber-update-") && file.name.endsWith(".apk")))
        }?.forEach { it.delete() }
    }
}
