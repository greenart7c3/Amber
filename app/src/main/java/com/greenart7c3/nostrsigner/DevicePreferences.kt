package com.greenart7c3.nostrsigner

import android.content.Context
import androidx.core.content.edit
import com.greenart7c3.nostrsigner.models.AppIconColor
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.AppIconStyle
import com.greenart7c3.nostrsigner.models.ThemeMode

object DevicePreferences {
    fun shouldShowRationale(context: Context): Boolean? {
        if (!appPreferences(context).contains(SettingsKeys.RATIONALE.key)) {
            return null
        }
        return appPreferences(context).getBoolean(SettingsKeys.RATIONALE.key, true)
    }

    fun updateShouldShowRationale(context: Context, value: Boolean) {
        appPreferences(context).edit {
            apply {
                putBoolean(SettingsKeys.RATIONALE.key, value)
            }
        }
    }

    fun getThemeMode(context: Context): ThemeMode = appPreferences(context).enumOr(SettingsKeys.THEME_MODE, ThemeMode.SYSTEM)

    fun updateThemeMode(context: Context, mode: ThemeMode) {
        appPreferences(context).edit {
            apply {
                putString(SettingsKeys.THEME_MODE.key, mode.name)
            }
        }
        LocalPreferences.settingsStore.themeMode.value = mode
    }

    fun getAppIcon(context: Context): AppIconSelection = AppIconSelection(
        style = appPreferences(context).enumOr(SettingsKeys.APP_ICON_STYLE, AppIconStyle.DEFAULT),
        color = appPreferences(context).enumOr(SettingsKeys.APP_ICON_COLOR, AppIconColor.AMBER),
    )

    fun updateAppIcon(context: Context, selection: AppIconSelection) {
        appPreferences(context).edit {
            apply {
                putString(SettingsKeys.APP_ICON_STYLE.key, selection.style.name)
                putString(SettingsKeys.APP_ICON_COLOR.key, selection.color.name)
            }
        }
    }

    fun getBatteryOptimization(context: Context): Boolean = appPreferences(context).getBoolean(SettingsKeys.BATERRY_OPTIMIZATION.key, false)

    fun updateBatteryOptimization(context: Context, value: Boolean) {
        appPreferences(context).edit {
            apply {
                putBoolean(SettingsKeys.BATERRY_OPTIMIZATION.key, value)
            }
        }
    }

    fun getStartServiceOnBoot(context: Context): Boolean = appPreferences(context).getBoolean(SettingsKeys.START_SERVICE_ON_BOOT.key, true)

    fun updateStartServiceOnBoot(context: Context, enabled: Boolean) {
        appPreferences(context).edit {
            apply {
                putBoolean(SettingsKeys.START_SERVICE_ON_BOOT.key, enabled)
            }
        }
        LocalPreferences.settingsStore.settings = LocalPreferences.loadSettingsFromEncryptedStorage(context)
    }
}
