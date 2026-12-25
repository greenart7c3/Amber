package com.greenart7c3.nostrsigner.commonsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionTest {

    @Test
    fun `serializes type and kind`() {
        val json = Permission("sign_event", 22242).toJson()
        assertEquals("""{"type":"sign_event","kind":22242}""", json)
    }

    @Test
    fun `omits kind when null`() {
        val json = Permission("connect", null).toJson()
        assertEquals("""{"type":"connect"}""", json)
    }

    @Test
    fun `does not serialize the checked flag`() {
        val json = Permission("sign_event", 1, checked = false).toJson()
        assertEquals("""{"type":"sign_event","kind":1}""", json)
    }

    @Test
    fun `deserializes type and kind`() {
        val permission = Permission.fromJson("""{"type":"sign_event","kind":22242}""")
        assertEquals(Permission("sign_event", 22242), permission)
        assertTrue(permission.checked)
    }

    @Test
    fun `deserializes missing kind as null`() {
        val permission = Permission.fromJson("""{"type":"connect"}""")
        assertEquals("connect", permission.type)
        assertNull(permission.kind)
        assertTrue(permission.checked)
    }

    @Test
    fun `deserializes explicit null kind as null`() {
        val permission = Permission.fromJson("""{"type":"connect","kind":null}""")
        assertEquals(Permission("connect", null), permission)
    }

    @Test
    fun `ignores unknown fields`() {
        val permission = Permission.fromJson("""{"type":"connect","extra":"ignored"}""")
        assertEquals(Permission("connect", null), permission)
    }

    @Test
    fun `parses kind given as a string of digits`() {
        val permission = Permission.fromJson("""{"type":"sign_event","kind":"22242"}""")
        assertEquals(Permission("sign_event", 22242), permission)
    }

    @Test
    fun `falls back to null kind for non numeric kind`() {
        val permission = Permission.fromJson("""{"type":"sign_event","kind":"abc"}""")
        assertEquals(Permission("sign_event", null), permission)
    }

    @Test
    fun `round trips a list of permissions`() {
        val permissions = listOf(
            Permission("sign_event", 22242),
            Permission("connect", null),
            Permission("nip04_encrypt", null, checked = false),
        )

        val json = Permission.listToJson(permissions)
        assertEquals("""[{"type":"sign_event","kind":22242},{"type":"connect"},{"type":"nip04_encrypt"}]""", json)
        val parsed = Permission.listFromJson(json)

        assertEquals(
            listOf("sign_event" to 22242, "connect" to null, "nip04_encrypt" to null),
            parsed.map { it.type to it.kind },
        )
        assertTrue(parsed.all { it.checked })
    }

    @Test
    fun `describes a known kind by its string`() {
        assertEquals(PermissionText.Resource(Res.string.event_kind_1), Permission("sign_event", 1).description())
    }

    @Test
    fun `describes an unlisted kind by its NIP, then by number`() {
        val kindWithItsOwnString = 30443
        val kindNoTableLists = 987654
        assertEquals(PermissionText.Resource(Res.string.event_kind_30443), Permission("sign_event", kindWithItsOwnString).description())
        assertEquals(PermissionText.Resource(Res.string.event_kind, "$kindNoTableLists"), Permission("sign_event", kindNoTableLists).description())
        assertEquals(PermissionText.Resource(Res.string.nip_44), Permission("nip", 44).description())
        assertEquals(PermissionText.Resource(Res.string.nip_kind, "12"), Permission("nip", 12).description())
    }

    @Test
    fun `describes connect as a sentence or as the short label`() {
        assertEquals(
            PermissionText.Resource(Res.string.would_like_your_permission_to_read_your_public_key_and_sign_events_on_your_behalf),
            Permission("connect", null).description(),
        )
        assertEquals(PermissionText.Resource(Res.string.connect), Permission("connect", null).description(shouldTranslateConnect = true))
    }

    @Test
    fun `shows an unknown permission type as is`() {
        assertEquals(PermissionText.Literal("frobnicate"), Permission("frobnicate", null).description())
    }

    @Test
    fun `basicGrantLabelStyle distinguishes sign_event, relay auth, and direct permissions`() {
        assertEquals(BasicGrantLabelStyle.SIGN_EVENT, Permission("sign_event", 1).basicGrantLabelStyle())
        assertEquals(BasicGrantLabelStyle.SIGN_EVENT, Permission("SIGN_EVENT", 5).basicGrantLabelStyle())
        assertEquals(BasicGrantLabelStyle.SIGN_EVENT_ALL_RELAYS, Permission("sign_event", 22242).basicGrantLabelStyle())
        assertEquals(BasicGrantLabelStyle.DIRECT, Permission("decrypt_clear_text", null).basicGrantLabelStyle())
        assertEquals(BasicGrantLabelStyle.DIRECT, Permission("get_public_key", null).basicGrantLabelStyle())
    }

    @Test
    fun `basicPermissions contains no duplicate type and kind pairs`() {
        val pairs = basicPermissions.map { it.type.lowercase() to it.kind }
        assertEquals(pairs.size, pairs.distinct().size)
        assertTrue(basicPermissions.isNotEmpty())
    }
}
