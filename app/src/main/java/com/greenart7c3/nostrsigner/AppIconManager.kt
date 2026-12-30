package com.greenart7c3.nostrsigner

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.greenart7c3.nostrsigner.models.AppIconSelection

internal interface ComponentEnabledStore {
    fun getState(packageName: String, className: String): Int
    fun setState(packageName: String, className: String, newState: Int, flags: Int)
}

private class PackageManagerComponentStore(
    private val packageManager: PackageManager,
) : ComponentEnabledStore {
    override fun getState(packageName: String, className: String): Int = packageManager.getComponentEnabledSetting(ComponentName(packageName, className))

    override fun setState(packageName: String, className: String, newState: Int, flags: Int) {
        packageManager.setComponentEnabledSetting(ComponentName(packageName, className), newState, flags)
    }
}

object AppIconManager {
    fun activeComponentName(context: Context): ComponentName = ComponentName(context.packageName, currentSelection(context).aliasClassName)

    fun currentSelection(context: Context): AppIconSelection = activeSelection(
        packageName = context.packageName,
        store = PackageManagerComponentStore(context.packageManager),
        fallback = DevicePreferences.getAppIcon(context),
    )

    fun notificationSelection(context: Context): AppIconSelection = DevicePreferences.getAppIcon(context)

    fun applySelection(context: Context, selection: AppIconSelection) {
        switchLauncherAlias(
            packageName = context.packageName,
            store = PackageManagerComponentStore(context.packageManager),
            target = selection,
        )
        DevicePreferences.updateAppIcon(context, selection)
        LauncherShortcuts.publish(context)
    }

    internal fun activeSelection(
        packageName: String,
        store: ComponentEnabledStore,
        fallback: AppIconSelection,
    ): AppIconSelection {
        val enabled = AppIconSelection.ALL.firstOrNull { selection ->
            store.getState(packageName, selection.aliasClassName) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        if (enabled != null) return enabled
        val defaultState = store.getState(packageName, AppIconSelection.DEFAULT.aliasClassName)
        if (defaultState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) return AppIconSelection.DEFAULT
        return fallback
    }

    internal fun switchLauncherAlias(
        packageName: String,
        store: ComponentEnabledStore,
        target: AppIconSelection,
    ) {
        enableTargetAliasFirst(packageName, store, target)
        disableOtherEnabledAliases(packageName, store, target)
    }

    private fun enableTargetAliasFirst(
        packageName: String,
        store: ComponentEnabledStore,
        target: AppIconSelection,
    ) {
        val currentState = store.getState(packageName, target.aliasClassName)
        val alreadyEnabled = isSelectionEnabled(target, currentState)
        if (!alreadyEnabled) {
            store.setState(
                packageName,
                target.aliasClassName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }

    private fun disableOtherEnabledAliases(
        packageName: String,
        store: ComponentEnabledStore,
        target: AppIconSelection,
    ) {
        AppIconSelection.ALL
            .filter { it != target }
            .forEach { other ->
                val state = store.getState(packageName, other.aliasClassName)
                if (isSelectionEnabled(other, state)) {
                    store.setState(
                        packageName,
                        other.aliasClassName,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
    }

    private fun isSelectionEnabled(selection: AppIconSelection, state: Int): Boolean = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
        (selection == AppIconSelection.DEFAULT && state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
}
