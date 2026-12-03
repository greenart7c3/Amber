package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.FileOutputStream

object AppIconStore {
    private const val DIR = "app_icons"

    fun resolveIconPath(context: Context, packageName: String): String? {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val file = File(dir, "$packageName.png")

        if (!file.exists()) {
            val drawable = runCatching {
                context.packageManager.getApplicationIcon(packageName)
            }.getOrNull() ?: return null

            val saved = runCatching {
                FileOutputStream(file).use { out ->
                    drawable.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }.isSuccess

            if (!saved) return null
        }

        return file.absolutePath
    }

    fun isStoredIcon(context: Context, path: String): Boolean = isStoredIcon(File(context.filesDir, DIR), path)

    internal fun isStoredIcon(dir: File, path: String): Boolean = runCatching {
        File(path).isAbsolute && parentAfterResolvingDotDotAndSymlinks(File(path)) == dir.canonicalFile
    }.getOrDefault(false)

    private fun parentAfterResolvingDotDotAndSymlinks(file: File): File? = file.canonicalFile.parentFile
}
