package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.REMEMBER_FOREVER
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_FULLY_TRUST
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullTrustPolicyTest {
    private val rejectDelete = AppPermissionRecord(
        type = "SIGN_EVENT",
        kind = 5,
        acceptable = false,
        rememberType = 4,
        acceptUntil = 0L,
        rejectUntil = REMEMBER_FOREVER,
    )

    @Test
    fun `withFullTrust toggles signPolicy while preserving explicit permissions`() {
        val fullTrustApp = AppWithPermissions(
            app = AppRecord(key = "client-1", signPolicy = SIGN_POLICY_FULLY_TRUST),
            permissions = mutableListOf(rejectDelete),
        )

        val downgraded = fullTrustApp.withFullTrust(false)
        assertEquals(SIGN_POLICY_MANUAL, downgraded.app.signPolicy)
        assertEquals(listOf(rejectDelete), downgraded.permissions)
        assertNull(isRemembered(downgraded.app.signPolicy, null))
        assertEquals(false, isRemembered(downgraded.app.signPolicy, rejectDelete))

        val upgraded = downgraded.withFullTrust(true)
        assertEquals(SIGN_POLICY_FULLY_TRUST, upgraded.app.signPolicy)
        assertEquals(listOf(rejectDelete), upgraded.permissions)
        assertEquals(true, isRemembered(upgraded.app.signPolicy, null))
        assertEquals(false, isRemembered(upgraded.app.signPolicy, rejectDelete))
    }

    @Test
    fun `withoutAllPermissions clears permissions and downgrades full trust and basic to manual`() {
        val fullTrustApp = AppWithPermissions(
            app = AppRecord(key = "client-1", signPolicy = SIGN_POLICY_FULLY_TRUST),
            permissions = mutableListOf(rejectDelete),
        )
        val basicApp = AppWithPermissions(
            app = AppRecord(key = "client-2", signPolicy = 0),
            permissions = mutableListOf(rejectDelete),
        )

        val clearedFullTrust = fullTrustApp.withoutAllPermissions()
        assertEquals(SIGN_POLICY_MANUAL, clearedFullTrust.app.signPolicy)
        assertTrue(clearedFullTrust.permissions.isEmpty())
        assertNull(isRemembered(clearedFullTrust.app.signPolicy, null))

        val clearedBasic = basicApp.withoutAllPermissions()
        assertEquals(SIGN_POLICY_MANUAL, clearedBasic.app.signPolicy)
        assertTrue(clearedBasic.permissions.isEmpty())
        assertNull(isRemembered(clearedBasic.app.signPolicy, null))
    }
}
