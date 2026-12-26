package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.commonsui.BasicGrantLabelStyle
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account_backup_tips_md
import com.greenart7c3.nostrsigner.commonsui.autoSignKindDisplayLabel
import com.greenart7c3.nostrsigner.commonsui.autoSignNonEventLabel
import com.greenart7c3.nostrsigner.commonsui.auto_sign_add_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_add_kinds_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_filter_mode
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_all_except_muted
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_all_except_muted_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_only_selected
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_only_selected_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_muted_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_no_muted_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_no_selected_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_non_event_requests
import com.greenart7c3.nostrsigner.commonsui.auto_sign_non_event_requests_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_channel_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_permission_blocked
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_subtitle
import com.greenart7c3.nostrsigner.commonsui.auto_sign_search_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_selected_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_signed_event_kind
import com.greenart7c3.nostrsigner.commonsui.auto_signed_event_kind_count
import com.greenart7c3.nostrsigner.commonsui.auto_signed_request
import com.greenart7c3.nostrsigner.commonsui.auto_signed_request_count
import com.greenart7c3.nostrsigner.commonsui.auto_signed_summary
import com.greenart7c3.nostrsigner.commonsui.backup_account_already_exists
import com.greenart7c3.nostrsigner.commonsui.backup_accounts_found
import com.greenart7c3.nostrsigner.commonsui.backup_and_migration
import com.greenart7c3.nostrsigner.commonsui.backup_app_already_exists
import com.greenart7c3.nostrsigner.commonsui.backup_apps_decrypt_failed
import com.greenart7c3.nostrsigner.commonsui.backup_check_relays_hint
import com.greenart7c3.nostrsigner.commonsui.backup_checking_relays
import com.greenart7c3.nostrsigner.commonsui.backup_confirm_sensitive_checkbox
import com.greenart7c3.nostrsigner.commonsui.backup_decrypt_button
import com.greenart7c3.nostrsigner.commonsui.backup_decrypting
import com.greenart7c3.nostrsigner.commonsui.backup_error_empty
import com.greenart7c3.nostrsigner.commonsui.backup_error_invalid_format
import com.greenart7c3.nostrsigner.commonsui.backup_error_read_failed
import com.greenart7c3.nostrsigner.commonsui.backup_error_too_large
import com.greenart7c3.nostrsigner.commonsui.backup_error_unsupported_version
import com.greenart7c3.nostrsigner.commonsui.backup_error_wrong_password
import com.greenart7c3.nostrsigner.commonsui.backup_export_saved
import com.greenart7c3.nostrsigner.commonsui.backup_export_verify_passphrase
import com.greenart7c3.nostrsigner.commonsui.backup_has_recovery_phrase
import com.greenart7c3.nostrsigner.commonsui.backup_include_applications
import com.greenart7c3.nostrsigner.commonsui.backup_include_applications_desktop_note
import com.greenart7c3.nostrsigner.commonsui.backup_partial_warning
import com.greenart7c3.nostrsigner.commonsui.backup_restore_summary
import com.greenart7c3.nostrsigner.commonsui.backup_restoring
import com.greenart7c3.nostrsigner.commonsui.backup_select_accounts_and_apps
import com.greenart7c3.nostrsigner.commonsui.backup_select_accounts_to_export
import com.greenart7c3.nostrsigner.commonsui.backup_select_all
import com.greenart7c3.nostrsigner.commonsui.backup_select_none
import com.greenart7c3.nostrsigner.commonsui.backup_sensitive_permissions_warning
import com.greenart7c3.nostrsigner.commonsui.backup_skipped_incompatible_apps
import com.greenart7c3.nostrsigner.commonsui.backup_windows_hello_prompt_export
import com.greenart7c3.nostrsigner.commonsui.basicGrantLabelStyle
import com.greenart7c3.nostrsigner.commonsui.basicPermissions
import com.greenart7c3.nostrsigner.commonsui.basic_permissions_included
import com.greenart7c3.nostrsigner.commonsui.choose_backup_file
import com.greenart7c3.nostrsigner.commonsui.connect_permissions_count
import com.greenart7c3.nostrsigner.commonsui.connect_permissions_forever_note
import com.greenart7c3.nostrsigner.commonsui.crash_report_send_prompt
import com.greenart7c3.nostrsigner.commonsui.d_approve
import com.greenart7c3.nostrsigner.commonsui.d_auto_locked_body
import com.greenart7c3.nostrsigner.commonsui.d_auto_locked_title
import com.greenart7c3.nostrsigner.commonsui.d_change_passphrase_disables_hello
import com.greenart7c3.nostrsigner.commonsui.d_keep_in_tray_sub
import com.greenart7c3.nostrsigner.commonsui.d_lock_after_hint
import com.greenart7c3.nostrsigner.commonsui.d_lock_never_confirm_button
import com.greenart7c3.nostrsigner.commonsui.d_lock_never_confirm_title
import com.greenart7c3.nostrsigner.commonsui.d_lock_never_warning
import com.greenart7c3.nostrsigner.commonsui.d_locked_signing_paused
import com.greenart7c3.nostrsigner.commonsui.d_public_key
import com.greenart7c3.nostrsigner.commonsui.d_route_incoming_title
import com.greenart7c3.nostrsigner.commonsui.d_socket_name_unverified
import com.greenart7c3.nostrsigner.commonsui.d_start_minimized
import com.greenart7c3.nostrsigner.commonsui.d_start_minimized_sub
import com.greenart7c3.nostrsigner.commonsui.d_tray_icon
import com.greenart7c3.nostrsigner.commonsui.d_tray_icon_black
import com.greenart7c3.nostrsigner.commonsui.d_tray_icon_default
import com.greenart7c3.nostrsigner.commonsui.d_tray_icon_white
import com.greenart7c3.nostrsigner.commonsui.d_tray_locked
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_confirm
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_corrupt
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_disable_failed
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_disabled
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_enable_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_enabled
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_failed
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_key_missing
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_not_configured
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_prompt_enable
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_prompt_logout
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_prompt_unlock
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_store_failed
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_sub
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_upgrade_required
import com.greenart7c3.nostrsigner.commonsui.decrypt_data_using_nip_44_v3
import com.greenart7c3.nostrsigner.commonsui.encrypt_data_using_nip_44_v3
import com.greenart7c3.nostrsigner.commonsui.event_kind
import com.greenart7c3.nostrsigner.commonsui.event_kind_1
import com.greenart7c3.nostrsigner.commonsui.event_kind_10008
import com.greenart7c3.nostrsigner.commonsui.event_kind_10012
import com.greenart7c3.nostrsigner.commonsui.event_kind_30443
import com.greenart7c3.nostrsigner.commonsui.event_kind_5000_5999
import com.greenart7c3.nostrsigner.commonsui.export_encrypted_backup
import com.greenart7c3.nostrsigner.commonsui.export_failed
import com.greenart7c3.nostrsigner.commonsui.for_all_relays
import com.greenart7c3.nostrsigner.commonsui.formatAutoSignSummary
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.invalid_request
import com.greenart7c3.nostrsigner.commonsui.kill_switch_tile_label
import com.greenart7c3.nostrsigner.commonsui.kill_switch_tile_off
import com.greenart7c3.nostrsigner.commonsui.kill_switch_tile_on
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_message
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_required
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_required_message
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_title
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_binary_payload
import com.greenart7c3.nostrsigner.commonsui.nip44v3PayloadText
import com.greenart7c3.nostrsigner.commonsui.notify_on_auto_sign
import com.greenart7c3.nostrsigner.commonsui.notify_on_auto_sign_description
import com.greenart7c3.nostrsigner.commonsui.open_notification_settings
import com.greenart7c3.nostrsigner.commonsui.read_your_public_key
import com.greenart7c3.nostrsigner.commonsui.restore_from_backup
import com.greenart7c3.nostrsigner.commonsui.sign
import com.greenart7c3.nostrsigner.commonsui.switch_relays
import com.greenart7c3.nostrsigner.commonsui.tor_connecting
import com.greenart7c3.nostrsigner.commonsui.tor_starting
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.Strings
import java.util.Locale
import org.jetbrains.compose.resources.StringResource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StringsTest {
    private val original = Locale.getDefault()

    @After
    fun restoreLocale() {
        Locale.setDefault(original)
    }

    private fun <T> inLanguage(tag: String, block: () -> T): T {
        Locale.setDefault(Locale.forLanguageTag(tag))
        return block()
    }

    private fun string(tag: String, resource: StringResource, vararg args: Any) = inLanguage(tag) { getStringBlocking(resource, *args) }

    private fun mayOnlyOverrideEnglishSpellings(tag: String) = tag == "en" || tag.startsWith("en-")

    private fun assertTranslatedEverywhere(resource: StringResource) {
        val english = string("en", resource)
        Strings.supportedLanguages.forEach { (tag, _) ->
            val value = string(tag, resource)
            assertTrue("$resource missing for $tag", value.isNotBlank())
            if (!mayOnlyOverrideEnglishSpellings(tag)) assertNotEquals("$resource not translated for $tag", english, value)
        }
    }

    @Test
    fun everyShippedLanguageHasItsTranslation() {
        assertTranslatedEverywhere(Res.string.event_kind_1)
    }

    @Test
    fun translationsDifferAcrossLanguages() {
        assertEquals("Short text note", string("en", Res.string.event_kind_1))
        assertEquals("Kurztext-Note", string("de", Res.string.event_kind_1))
        assertEquals("Nota de texto corta", string("es", Res.string.event_kind_1))
    }

    @Test
    fun britishEnglishOverridesSpelling() {
        assertEquals("Favourite relays list", string("en-GB", Res.string.event_kind_10012))
        assertEquals("Favorite relays list", string("en", Res.string.event_kind_10012))
        assertEquals(
            "Closing the window minimises Amber to the system tray so it keeps answering requests.",
            string("en-GB", Res.string.d_keep_in_tray_sub),
        )
    }

    @Test
    fun `british English falls back to the English file for strings it does not override`() {
        assertEquals("Short text note", string("en-GB", Res.string.event_kind_1))
    }

    @Test
    fun `an ellipsis in the XML renders as an ellipsis`() {
        assertEquals("Starting Tor…", string("en", Res.string.tor_starting))
        assertEquals("Tor wird gestartet…", string("de", Res.string.tor_starting))
    }

    @Test
    fun `an apostrophe in the XML renders as an apostrophe`() {
        assertTrue(string("en", Res.string.d_socket_name_unverified).contains("Amber can't verify it"))
        assertTrue(string("fr", Res.string.d_socket_name_unverified).contains("N'approuvez"))
    }

    @Test
    fun formatArgumentsAreSubstituted() {
        assertTrue(string("en", Res.string.event_kind, "12345").contains("12345"))
        assertTrue(string("de", Res.string.d_public_key, "npub1abc").contains("npub1abc"))
        assertTrue(string("ja", Res.string.d_public_key, "npub1abc").contains("npub1abc"))
        assertEquals("positional %1\$s is substituted", "Export failed: boom", string("en", Res.string.export_failed, "boom"))
    }

    @Test
    fun `line breaks and apostrophes in the XML text are shown as written`() {
        assertTrue(string("en", Res.string.account_backup_tips_md).contains("\n\nYour account is secured"))
        assertTrue(string("en", Res.string.d_socket_name_unverified).contains("Amber can't verify it"))
    }

    @Test
    fun aDoubledPercentIsALiteralPercent() {
        assertEquals("Connecting to Tor: 45%", string("en", Res.string.tor_connecting, 45))
    }

    @Test
    fun signEventDescriptionsMatchAndroidMapping() = inLanguage("en") {
        assertEquals("Metadata", Permission("sign_event", 0).localizedBlocking())
        assertEquals("Zap", Permission("sign_event", 9735).localizedBlocking())
        assertEquals("Gift wrap", Permission("sign_event", 1059).localizedBlocking())
    }

    @Test
    fun `a kind between 5000 and 5999 gets the range description`() = inLanguage("en") {
        assertEquals(getStringBlocking(Res.string.event_kind_5000_5999), Permission("sign_event", 5123).localizedBlocking())
    }

    @Test
    fun `kinds 30443 and 10008 resolve like on Android`() = inLanguage("en") {
        assertEquals(getStringBlocking(Res.string.event_kind_30443), Permission("sign_event", 30443).localizedBlocking())
        assertEquals(getStringBlocking(Res.string.event_kind_10008), Permission("sign_event", 10008).localizedBlocking())
    }

    @Test
    fun unknownKindFallsBackToNipOrKindNumber() = inLanguage("en") {
        val text = Permission("sign_event", 987654).localizedBlocking()
        assertTrue("should mention the kind number", text.contains("987654"))
    }

    @Test
    fun desktopUiStringsResolveInEnglish() {
        assertEquals("Approve", string("en", Res.string.d_approve))
        assertEquals("Incoming requests", string("en", Res.string.d_route_incoming_title))
    }

    @Test
    fun desktopUiStringsAreTranslatedInEveryLanguage() {
        assertTranslatedEverywhere(Res.string.d_approve)
        assertTranslatedEverywhere(Res.string.d_socket_name_unverified)
        listOf(
            Res.string.d_windows_hello,
            Res.string.d_windows_hello_sub,
            Res.string.d_windows_hello_not_configured,
            Res.string.d_windows_hello_prompt_unlock,
            Res.string.d_windows_hello_prompt_enable,
            Res.string.d_windows_hello_prompt_logout,
            Res.string.d_windows_hello_enabled,
            Res.string.d_windows_hello_disabled,
            Res.string.d_windows_hello_failed,
            Res.string.d_windows_hello_key_missing,
            Res.string.d_windows_hello_store_failed,
            Res.string.d_windows_hello_confirm,
            Res.string.d_windows_hello_corrupt,
            Res.string.d_windows_hello_disable_failed,
            Res.string.d_windows_hello_upgrade_required,
            Res.string.d_windows_hello_enable_passphrase,
            Res.string.d_change_passphrase_disables_hello,
            Res.string.d_tray_locked,
            Res.string.d_locked_signing_paused,
            Res.string.d_auto_locked_title,
            Res.string.d_auto_locked_body,
            Res.string.d_lock_after_hint,
            Res.string.d_lock_never_confirm_title,
            Res.string.d_lock_never_warning,
            Res.string.d_lock_never_confirm_button,
            Res.string.d_start_minimized,
            Res.string.d_start_minimized_sub,
            Res.string.d_tray_icon,
            Res.string.d_tray_icon_default,
            Res.string.d_tray_icon_white,
            Res.string.d_tray_icon_black,
        ).forEach(::assertTranslatedEverywhere)

        Strings.supportedLanguages.forEach { (tag, _) ->
            val body = string(tag, Res.string.d_auto_locked_body, 60)
            assertTrue("d_auto_locked_body missing minutes for $tag", body.contains("60"))
        }
        assertTrue(string("en-GB", Res.string.d_lock_after_hint).contains("authorised"))
        assertEquals("Start minimised", string("en-GB", Res.string.d_start_minimized))
    }

    @Test
    fun requestDescriptionsAreTranslatedInEveryLanguage() {
        assertTranslatedEverywhere(Res.string.switch_relays)
        assertTranslatedEverywhere(Res.string.invalid_request)
    }

    @Test
    fun killSwitchTileStringsAreLocalizedInEveryLanguage() {
        assertTranslatedEverywhere(Res.string.kill_switch_tile_on)
        assertTranslatedEverywhere(Res.string.kill_switch_tile_off)
        Strings.supportedLanguages.forEach { (tag, _) ->
            assertTrue("kill_switch_tile_label missing for $tag", string(tag, Res.string.kill_switch_tile_label).isNotBlank())
        }
    }

    @Test
    fun rememberTypeLabelsAreLocalized() = inLanguage("en") {
        assertEquals("Just once", RememberType.NEVER.label())
        assertEquals("Always", RememberType.ALWAYS.label())
        assertEquals("1 day", RememberType.ONE_DAY.label())
        assertEquals("1 week", RememberType.ONE_WEEK.label())
    }

    @Test
    fun permissionTypesAreLocalized() {
        assertEquals("Read your public key", inLanguage("en") { Permission("get_public_key", null).localizedBlocking() })
        assertEquals(
            string("de", Res.string.read_your_public_key),
            inLanguage("de") { Permission("get_public_key", null).localizedBlocking() },
        )
    }

    @Test
    fun theUnverifiedSocketNameWarningIsTranslatedEverywhere() {
        assertEquals(
            "This tool chose its name itself and Amber can't verify it. Approve only if you just started it.",
            string("en", Res.string.d_socket_name_unverified),
        )
        assertTranslatedEverywhere(Res.string.d_socket_name_unverified)
    }

    @Test
    fun theCrashReportPromptSaysTheReportComesFromTheAccount() {
        assertTrue(string("en", Res.string.crash_report_send_prompt).contains("your public key"))
        assertTranslatedEverywhere(Res.string.crash_report_send_prompt)
    }

    @Test
    fun aBinaryNip44v3PayloadShowsItsSizeAndHexInsteadOfGarbledText() {
        val binary = ByteArray(50) { it.toByte() }
        binary[0] = 0xFF.toByte()
        val shown = inLanguage("en") { nip44v3PayloadText(binary) }
        val expectedHex = binary.take(48).joinToString(" ") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        assertEquals("Binary data (50 bytes)\n$expectedHex …", shown)
        assertEquals("plain text ✓", inLanguage("en") { nip44v3PayloadText("plain text ✓".encodeToByteArray()) })
        assertTranslatedEverywhere(Res.string.nip44_v3_binary_payload)
    }

    @Test
    fun theOsLocaleMatchesAShippedLanguage() {
        assertEquals("in", Strings.matchSystemLanguage(Locale.forLanguageTag("id-ID")))
        assertEquals("pt-BR", Strings.matchSystemLanguage(Locale.forLanguageTag("pt-BR")))
        assertEquals("it", Strings.matchSystemLanguage(Locale.forLanguageTag("it-IT")))
        assertEquals("en", Strings.matchSystemLanguage(Locale.forLanguageTag("nl-NL")))
    }

    @Test
    fun autoSignNotificationStringsAreTranslatedInEveryLanguage() {
        listOf(
            Res.string.auto_sign_notifications,
            Res.string.auto_sign_notifications_subtitle,
            Res.string.auto_sign_notifications_description,
            Res.string.auto_sign_notifications_channel_description,
            Res.string.auto_sign_filter_mode,
            Res.string.auto_sign_mode_all_except_muted,
            Res.string.auto_sign_mode_only_selected,
            Res.string.auto_sign_mode_all_except_muted_description,
            Res.string.auto_sign_mode_only_selected_description,
            Res.string.auto_sign_muted_kinds,
            Res.string.auto_sign_selected_kinds,
            Res.string.auto_sign_no_muted_kinds,
            Res.string.auto_sign_no_selected_kinds,
            Res.string.auto_sign_add_kinds,
            Res.string.auto_sign_add_kinds_description,
            Res.string.auto_sign_search_kinds,
            Res.string.auto_sign_non_event_requests,
            Res.string.auto_sign_non_event_requests_description,
            Res.string.encrypt_data_using_nip_44_v3,
            Res.string.decrypt_data_using_nip_44_v3,
            Res.string.auto_sign_notifications_permission_blocked,
            Res.string.open_notification_settings,
            Res.string.notify_on_auto_sign,
            Res.string.notify_on_auto_sign_description,
        ).forEach(::assertTranslatedEverywhere)

        assertEquals("Auto-signed Short text note (kind 1)", string("en", Res.string.auto_signed_event_kind, "Short text note", 1))
        assertEquals("Auto-signed Short text note (kind 1) (3x)", string("en", Res.string.auto_signed_event_kind_count, "Short text note", 1, 3))
        assertEquals("Auto-signed: sign PSBT", string("en", Res.string.auto_signed_request, "sign PSBT"))
        assertEquals("Auto-signed: sign PSBT (2x)", string("en", Res.string.auto_signed_request_count, "sign PSBT", 2))
        assertEquals("4 auto-signed requests", string("en", Res.string.auto_signed_summary, 4))
        inLanguage("en") {
            assertEquals("Short text note (1)", autoSignKindDisplayLabel(1))
            assertEquals("Event kind 99999", autoSignKindDisplayLabel(99999))
            assertEquals("Auto-signed: Event kind 99999", formatAutoSignSummary("SIGN_EVENT", 99999))
            assertEquals("Encrypt data using NIP-44 v3", autoSignNonEventLabel("NIP44_V3_ENCRYPT"))
        }
    }

    @Test
    fun localNetworkPermissionStringsAreTranslatedAndSubstituteHost() {
        listOf(
            Res.string.local_network_permission_title,
            Res.string.local_network_permission_message,
            Res.string.local_network_permission_required,
            Res.string.local_network_permission_required_message,
        ).forEach(::assertTranslatedEverywhere)

        Strings.supportedLanguages.forEach { (tag, _) ->
            val rationale = string(tag, Res.string.local_network_permission_message, "umbrel.local")
            val required = string(tag, Res.string.local_network_permission_required_message, "umbrel.local")
            assertTrue("local_network_permission_message missing host for $tag", rationale.contains("umbrel.local"))
            assertTrue("local_network_permission_required_message missing host for $tag", required.contains("umbrel.local"))
        }
    }

    @Test
    fun encryptedBackupAndMigrationStringsAreTranslatedInEveryLanguage() {
        listOf(
            Res.string.restore_from_backup,
            Res.string.export_encrypted_backup,
            Res.string.backup_and_migration,
            Res.string.choose_backup_file,
            Res.string.backup_decrypt_button,
            Res.string.backup_include_applications,
            Res.string.backup_include_applications_desktop_note,
            Res.string.backup_select_accounts_to_export,
            Res.string.backup_select_accounts_and_apps,
            Res.string.backup_select_all,
            Res.string.backup_select_none,
            Res.string.backup_error_empty,
            Res.string.backup_error_too_large,
            Res.string.backup_error_invalid_format,
            Res.string.backup_error_wrong_password,
            Res.string.backup_apps_decrypt_failed,
            Res.string.backup_account_already_exists,
            Res.string.backup_app_already_exists,
            Res.string.backup_has_recovery_phrase,
            Res.string.backup_sensitive_permissions_warning,
            Res.string.backup_confirm_sensitive_checkbox,
            Res.string.backup_export_verify_passphrase,
            Res.string.backup_windows_hello_prompt_export,
            Res.string.backup_check_relays_hint,
            Res.string.backup_restoring,
            Res.string.backup_checking_relays,
        ).forEach(::assertTranslatedEverywhere)

        Strings.supportedLanguages.forEach { (tag, _) ->
            assertTrue(string(tag, Res.string.backup_decrypting, 1, 3).contains("1"))
            assertTrue(string(tag, Res.string.backup_accounts_found, 2, "backup.jsonl").contains("backup.jsonl"))
            assertTrue(string(tag, Res.string.backup_error_unsupported_version, "2.0").contains("2.0"))
            assertTrue(string(tag, Res.string.backup_error_read_failed, "IO").contains("IO"))
            assertTrue(string(tag, Res.string.backup_partial_warning, "2, 4").contains("2, 4"))
            assertTrue(string(tag, Res.string.backup_skipped_incompatible_apps, 3).contains("3"))
            assertTrue(string(tag, Res.string.backup_restore_summary, 1, 2, 5).contains("5"))
            assertTrue(string(tag, Res.string.backup_export_saved, 2).contains("2"))
        }
    }

    @Test
    fun basicPermissionsIncludedAndLabelsResolveInEveryLanguage() {
        val english = string("en", Res.string.basic_permissions_included, basicPermissions.size)
        assertEquals("Included permissions (${basicPermissions.size})", english)
        Strings.supportedLanguages.forEach { (tag, _) ->
            val value = string(tag, Res.string.basic_permissions_included, basicPermissions.size)
            assertTrue("basic_permissions_included missing count for $tag", value.contains(basicPermissions.size.toString()))
            if (!mayOnlyOverrideEnglishSpellings(tag)) {
                assertNotEquals("basic_permissions_included not translated for $tag", english, value)
            }
        }
        inLanguage("en") {
            val kind1 = Permission("sign_event", 1)
            val relayAuth = Permission("sign_event", 22242)
            val decrypt = Permission("decrypt_clear_text", null)
            assertEquals(BasicGrantLabelStyle.SIGN_EVENT, kind1.basicGrantLabelStyle())
            assertEquals("Sign Short text note", getStringBlocking(Res.string.sign, kind1.localizedBlocking()))
            assertEquals(BasicGrantLabelStyle.SIGN_EVENT_ALL_RELAYS, relayAuth.basicGrantLabelStyle())
            assertEquals(
                "Sign Client authentication (All relays)",
                "${getStringBlocking(Res.string.sign, relayAuth.localizedBlocking())} (${getStringBlocking(Res.string.for_all_relays)})",
            )
            assertEquals(BasicGrantLabelStyle.DIRECT, decrypt.basicGrantLabelStyle())
            assertEquals("Decrypt text messages", decrypt.localizedBlocking())
        }
    }

    @Test
    fun connectPermissionStringsResolveInEveryLanguage() {
        assertTranslatedEverywhere(Res.string.connect_permissions_forever_note)
        val englishCount = string("en", Res.string.connect_permissions_count, 2, 5)
        assertEquals("Permissions (2/5)", englishCount)
        Strings.supportedLanguages.forEach { (tag, _) ->
            val value = string(tag, Res.string.connect_permissions_count, 2, 5)
            assertTrue("connect_permissions_count missing selected count for $tag", value.contains("2"))
            assertTrue("connect_permissions_count missing total count for $tag", value.contains("5"))
            if (!mayOnlyOverrideEnglishSpellings(tag)) {
                assertNotEquals("connect_permissions_count not translated for $tag", englishCount, value)
            }
        }
    }
}
