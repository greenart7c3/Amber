package com.greenart7c3.nostrsigner.commonsui

import org.jetbrains.compose.resources.StringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSignLabelsTest {
    private fun fakeResolveText(text: PermissionText): String = when (text) {
        is PermissionText.Literal -> text.text
        is PermissionText.Resource -> when (text.resource) {
            Res.string.event_kind_1 -> "Short text note"
            Res.string.event_kind -> "Event kind ${text.args.firstOrNull().orEmpty()}"
            Res.string.encrypt_data_using_nip_44_v3 -> "Encrypt data using NIP-44 v3"
            Res.string.decrypt_data_using_nip_44_v3 -> "Decrypt data using NIP-44 v3"
            Res.string.sign_psbt -> "sign PSBT"
            else -> text.resource.key
        }
    }

    private fun fakeResolveString(res: StringResource, args: Array<out Any>): String = when (res) {
        Res.string.auto_signed_event_kind -> "Auto-signed ${args[0]} (kind ${args[1]})"
        Res.string.auto_signed_event_kind_count -> "Auto-signed ${args[0]} (kind ${args[1]}) (${args[2]}x)"
        Res.string.auto_signed_request -> "Auto-signed: ${args[0]}"
        Res.string.auto_signed_request_count -> "Auto-signed: ${args[0]} (${args[1]}x)"
        else -> res.key
    }

    @Test
    fun knownKindHasNamedDescriptionAndDisplaysKindNumberOnce() {
        assertTrue(hasNamedEventKindDescription(1))
        assertEquals("Short text note (1)", autoSignKindDisplayLabel(1, ::fakeResolveText))
        assertEquals(
            "Auto-signed Short text note (kind 1)",
            formatAutoSignSummary("SIGN_EVENT", 1, 1, ::fakeResolveText, ::fakeResolveString),
        )
        assertEquals(
            "Auto-signed Short text note (kind 1) (3x)",
            formatAutoSignSummary("SIGN_EVENT", 1, 3, ::fakeResolveText, ::fakeResolveString),
        )
    }

    @Test
    fun unknownCustomKindDoesNotRepeatKindNumber() {
        assertFalse(hasNamedEventKindDescription(99999))
        assertEquals("Event kind 99999", autoSignKindDisplayLabel(99999, ::fakeResolveText))
        assertEquals(
            "Auto-signed: Event kind 99999",
            formatAutoSignSummary("SIGN_EVENT", 99999, 1, ::fakeResolveText, ::fakeResolveString),
        )
        assertEquals(
            "Auto-signed: Event kind 99999 (2x)",
            formatAutoSignSummary("SIGN_EVENT", 99999, 2, ::fakeResolveText, ::fakeResolveString),
        )
        assertEquals(
            "Auto-signed: Event kind null",
            formatAutoSignSummary("SIGN_EVENT", null, 1, ::fakeResolveText, ::fakeResolveString),
        )
    }

    @Test
    fun nonEventLabelsDistinguishNip44v3AndFormatSummaries() {
        assertEquals("Encrypt data using NIP-44 v3", autoSignNonEventLabel("NIP44_V3_ENCRYPT", ::fakeResolveText))
        assertEquals("Decrypt data using NIP-44 v3", autoSignNonEventLabel("nip44v3_decrypt", ::fakeResolveText))
        assertEquals("sign PSBT", autoSignNonEventLabel("SIGN_PSBT", ::fakeResolveText))
        assertEquals(
            "Auto-signed: Encrypt data using NIP-44 v3 (Short text note)",
            formatAutoSignSummary("NIP44_V3_ENCRYPT", 1, 1, ::fakeResolveText, ::fakeResolveString),
        )
        assertEquals(
            "Auto-signed: Decrypt data using NIP-44 v3 (4x)",
            formatAutoSignSummary("NIP44_V3_DECRYPT", null, 4, ::fakeResolveText, ::fakeResolveString),
        )
        assertEquals(
            "Auto-signed: sign PSBT",
            formatAutoSignSummary("SIGN_PSBT", null, 1, ::fakeResolveText, ::fakeResolveString),
        )
    }

    @Test
    fun addingBuiltInKindAsCustomSelectsItWithoutCreatingDuplicateKeys() {
        val builtIn = availableAutoSignEventKinds(existingKinds = setOf(7))
        assertTrue(1 in builtIn)
        assertFalse(7 in builtIn)

        val customKinds = mutableListOf<Int>()
        val selectedKinds = mutableMapOf<Int, Boolean>()

        addCustomAutoSignKind(1, builtIn, customKinds, selectedKinds)
        assertEquals(emptyList<Int>(), customKinds)
        assertEquals(true, selectedKinds[1])

        addCustomAutoSignKind(99999, builtIn, customKinds, selectedKinds)
        addCustomAutoSignKind(99999, builtIn, customKinds, selectedKinds)
        addCustomAutoSignKind(88888, builtIn, customKinds, selectedKinds)
        assertEquals(listOf(88888, 99999), customKinds)
        assertEquals(true, selectedKinds[99999])
        assertEquals(true, selectedKinds[88888])

        val merged = mergeAutoSignKindCandidates(listOf(1) + customKinds, builtIn)
        assertEquals(merged.distinct(), merged)
        assertEquals(1, merged.count { it == 1 })
        assertEquals(1, merged.count { it == 99999 })
        assertEquals(88888, mergeAutoSignKindCandidates(customKinds, builtIn).first())
    }

    @Test
    fun matchingAutoSignEventKindsFiltersByNameAndNumber() {
        val kinds = listOf(1, 99999)
        assertEquals(kinds, matchingAutoSignEventKinds(kinds, "", ::fakeResolveText))
        assertEquals(listOf(1), matchingAutoSignEventKinds(kinds, "short text", ::fakeResolveText))
        assertEquals(listOf(99999), matchingAutoSignEventKinds(kinds, "999", ::fakeResolveText))
    }

    @Test
    fun defaultResolversFormatLabelsAndSummariesWithResources() {
        assertTrue(autoSignNonEventLabel("SIGN_PSBT").isNotBlank())
        assertTrue(autoSignKindDisplayLabel(1).contains("(1)"))
        assertTrue(formatAutoSignSummary("SIGN_EVENT", 1).contains("1"))
        assertTrue(matchingAutoSignEventKinds(listOf(1, 99999), "99999").contains(99999))
    }
}
