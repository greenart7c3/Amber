package com.greenart7c3.nostrsigner

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import com.greenart7c3.nostrsigner.service.DeviceUnlockPolicy

object KeystorePolicy {
    private const val REQUIRE_UNLOCKED_DEVICE = "require_unlocked_device"
    private const val ACTIVE_KEYSTORE_ALIAS = "active_keystore_alias"

    fun requireUnlockedDevice(context: Context): Boolean = appPreferences(context).getBoolean(REQUIRE_UNLOCKED_DEVICE, false)

    fun activeAlias(context: Context): String? = appPreferences(context).getString(ACTIVE_KEYSTORE_ALIAS, null)

    @SuppressLint("UseKtx")
    fun commitActiveAlias(context: Context, alias: String, requireUnlockedDevice: Boolean? = null): Boolean = appPreferences(context).edit()
        .putString(ACTIVE_KEYSTORE_ALIAS, alias)
        .apply { requireUnlockedDevice?.let { putBoolean(REQUIRE_UNLOCKED_DEVICE, it) } }
        .commit()

    fun requireAccess(context: Context) {
        DeviceUnlockPolicy.requireAccess(requireUnlockedDevice(context)) {
            context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked ?: true
        }
    }

    fun isLockedOut(context: Context): Boolean = requireUnlockedDevice(context) &&
        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
}
