package com.greenart7c3.nostrsigner.data

import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow

interface SettingsStore {
    var settings: AmberSettings

    val themeMode: MutableStateFlow<ThemeMode>
}
