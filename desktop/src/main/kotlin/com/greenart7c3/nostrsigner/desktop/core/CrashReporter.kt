package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.CrashReports
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip01Core.tags.people.PTag
import com.vitorpamplona.quartz.nip17Dm.NIP17Factory
import com.vitorpamplona.quartz.nip17Dm.messages.ChatMessageEvent
import com.vitorpamplona.quartz.nip40Expiration.expiration
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import kotlinx.coroutines.flow.MutableStateFlow

object CrashReporter {
    const val DEVELOPER_HEX_KEY = "7579076d9aff0a4cfdefa7e2045f2486c7e5d8bc63bfc6b45397233e1bbfcb19"
    private val REPORT_RELAYS = setOf(
        NormalizedRelayUrl(url = "wss://inbox.nostr.wine"),
        NormalizedRelayUrl(url = "wss://nostr.land"),
    )
    private const val THIRTY_DAYS_SECONDS = 30L * 86_400

    private val file: File get() = File(AppDirs.dataDir, "crash.trace")

    internal const val ENCRYPTED_HEADER = "AMBERCRASH1:"
    private const val CONTEXT = "crash.trace"

    val pending = MutableStateFlow<String?>(null)

    fun install() {
        pending.value = runCatching { file.takeIf { it.exists() }?.readText()?.ifBlank { null }?.takeUnless { it.startsWith(ENCRYPTED_HEADER) } }.getOrNull()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { save(e) }
            if (previous != null) previous.uncaughtException(thread, e) else e.printStackTrace()
        }
    }

    fun save(e: Throwable) {
        if (CrashReports.isJunkReport(e)) return
        val report = ReportAssembler.buildReport(e)
        AppDirs.writeAtomically(file, storedForm(e, report).toByteArray(Charsets.UTF_8))
        pending.value = report
    }

    private fun storedForm(e: Throwable, report: String): String {
        if (!PassphraseLock.isEnabled()) return report
        return runCatching { ENCRYPTED_HEADER + DesktopKeyStore.encryptString(report, CONTEXT) }
            .getOrElse { ReportAssembler.buildReport(e, includeMessages = false) }
    }

    fun loadAfterUnlock() {
        if (pending.value != null || !DesktopMasterKey.isMasterKeyAvailable()) return
        val stored = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() ?: return
        if (!stored.startsWith(ENCRYPTED_HEADER)) return
        pending.value = runCatching { DesktopKeyStore.decryptString(stored.removePrefix(ENCRYPTED_HEADER), CONTEXT) }
            .onFailure {
                AmberLogger.e("CrashReporter", "Discarding a crash report that cannot be decrypted", it)
                file.delete()
            }
            .getOrNull()
    }

    fun dismiss() {
        file.delete()
        pending.value = null
    }

    suspend fun send(account: DesktopAccount, report: String, anonymous: Boolean = false): Boolean {
        if (report.isBlank()) return false
        val template = ChatMessageEvent.build(msg = report, to = listOf(PTag(DEVELOPER_HEX_KEY))) {
            expiration(TimeUtils.now() + THIRTY_DAYS_SECONDS)
        }
        val signer = if (anonymous) NostrSignerInternal(KeyPair()) else account.signer
        val wraps = NIP17Factory().createMessageNIP17(template, signer).wraps
            .filter { !anonymous || it.recipientPubKey() == DEVELOPER_HEX_KEY }
        val client = AmberDesktop.newClient()
        return try {
            client.connect()
            val accepted = wraps.map { client.publishAndConfirm(it, REPORT_RELAYS, untilFirstAccept = true) }.any { it }
            if (accepted) dismiss()
            accepted
        } catch (e: Exception) {
            AmberLogger.e("CrashReporter", "Failed to send the crash report", e)
            false
        } finally {
            client.close()
        }
    }
}

object ReportAssembler {
    fun buildReport(e: Throwable, includeMessages: Boolean = true): String = buildString {
        append(e.javaClass.simpleName)
        append(": ")
        appendLine(BuildVariant.version + "-DESKTOP" + if (BuildVariant.isDebug) "-DEBUG" else "")
        appendLine()

        appendLine("| Prop | Value |")
        appendLine("|------|-------|")
        row("OS", "${System.getProperty("os.name")} ${System.getProperty("os.version")}")
        row("Arch", System.getProperty("os.arch"))
        row("Java", "${System.getProperty("java.vendor")} ${System.getProperty("java.version")}")
        System.getenv("XDG_CURRENT_DESKTOP")?.takeIf { it.isNotBlank() }?.let { row("Desktop", it) }
        System.getenv("XDG_SESSION_TYPE")?.takeIf { it.isNotBlank() }?.let { row("Session", it) }
        row("Thread", Thread.currentThread().name)
        val runtime = Runtime.getRuntime()
        row("Java heap", "max=${mb(runtime.maxMemory())}MB total=${mb(runtime.totalMemory())}MB free=${mb(runtime.freeMemory())}MB")
        appendLine()

        appendLine("```")
        appendCauseChain(e, includeMessages)
        appendLine("```")
    }

    private fun mb(bytes: Long): Long = bytes / (1024 * 1024)

    private fun StringBuilder.row(name: String, value: String?) {
        append("| ").append(name).append(" | ").append(redact(value ?: "")).appendLine(" |")
    }

    private fun StringBuilder.appendCauseChain(e: Throwable, includeMessages: Boolean) {
        val seenCausesByIdentity = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = e
        var depth = 0
        while (current != null && seenCausesByIdentity.add(current)) {
            val pad = "    ".repeat(depth)
            if (depth > 0) {
                appendLine()
                append(pad.dropLast(4)).appendLine("Cause:")
            }
            append(pad).appendLine(if (includeMessages) redact(current.toString()) else current.javaClass.name)
            current.stackTrace.forEach { append(pad).append("    ").appendLine(redact(it.toString())) }
            current = current.cause
            depth++
        }
    }

    fun redact(input: String): String {
        val home = System.getProperty("user.home").orEmpty()
        val withoutHome = if (home.length > 1) input.replace(home, "~") else input
        return CrashReports.redactKeys(withoutHome)
    }
}
