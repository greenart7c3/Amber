package com.greenart7c3.nostrsigner

import android.content.res.Resources
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

object AppLanguage {
    fun apply(tags: String?) {
        val locales = LocaleListCompat.forLanguageTags(tags.orEmpty())
        AppCompatDelegate.setApplicationLocales(locales)
        Locale.setDefault(locales[0] ?: Resources.getSystem().configuration.locales[0])
    }
}
