package com.greenart7c3.nostrsigner.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BunkerConnectPermissionsTest {
    @Test
    fun `parseConnectPermissions defaults all requested permissions to unchecked`() {
        val permissions = parseConnectPermissions("sign_event:1,sign_event:22242,nip44_encrypt,nip:44")!!

        assertEquals(
            listOf("sign_event" to 1, "sign_event" to 22242, "nip44_encrypt" to null, "nip" to 44),
            permissions.map { it.type to it.kind },
        )
        assertTrue(permissions.none { it.checked })
    }

    @Test
    fun `parseConnectPermissions returns null when no permissions param is present`() {
        assertNull(parseConnectPermissions(null))
    }
}
