package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.cli.Args
import com.greenart7c3.nostrsigner.cli.CliError
import com.greenart7c3.nostrsigner.cli.Exit
import com.greenart7c3.nostrsigner.commonsui.Permission
import kotlinx.serialization.SerializationException
import org.junit.jupiter.api.Assertions.assertEquals

class CliArgsAndPermissionFuzzTest {
    @FuzzTest
    fun fuzzCliArgs(data: FuzzedDataProvider) {
        val count = data.consumeInt(0, 16)
        val arguments = List(count) { data.consumeString(48) }
        try {
            Args.parse(arguments)
        } catch (e: CliError) {
            assertEquals(Exit.USAGE, e.code)
        }
    }

    @FuzzTest
    fun fuzzPermissionJson(data: FuzzedDataProvider) {
        val type = data.consumeString(32)
        val hasKind = data.consumeBoolean()
        val kind = if (hasKind) data.consumeInt() else null
        val permission = Permission(type = type, kind = kind)
        permission.description(shouldTranslateConnect = true)
        permission.description(shouldTranslateConnect = false)
        assertEquals(permission, Permission.fromJson(permission.toJson()))

        val raw = data.consumeRemainingAsString()
        parsePermissionSilently(raw)
        parsePermissionListSilently(raw)
    }

    private fun parsePermissionSilently(raw: String) {
        try {
            val permission = Permission.fromJson(raw)
            assertEquals(permission, Permission.fromJson(permission.toJson()))
        } catch (_: SerializationException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: NoSuchElementException) {
        }
    }

    private fun parsePermissionListSilently(raw: String) {
        try {
            val permissions = Permission.listFromJson(raw)
            assertEquals(permissions, Permission.listFromJson(Permission.listToJson(permissions)))
        } catch (_: SerializationException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: NoSuchElementException) {
        }
    }
}
