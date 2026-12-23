package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.CrashReports
import com.greenart7c3.nostrsigner.common.PrivateHosts
import com.greenart7c3.nostrsigner.common.resolveDmInboxRelays
import com.greenart7c3.nostrsigner.common.wrapsForRecipient
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.fetchAll
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

object CrashReporter {
    const val DEVELOPER_HEX_KEY = "7579076d9aff0a4cfdefa7e2045f2486c7e5d8bc63bfc6b45397233e1bbfcb19"
    private const val THIRTY_DAYS_SECONDS = 30L * 86_400
    private const val FETCH_TIMEOUT_MS = 10_000L
    private const val TOR_FETCH_TIMEOUT_MS = 30_000L
    private const val PUBLISH_TIMEOUT_SECONDS = 15L
    private const val TOR_PUBLISH_TIMEOUT_SECONDS = 60L

    private val file: File get() = File(AppDirs.dataDir, "crash.trace")

    internal const val ENCRYPTED_HEADER = "AMBERCRASH1:"
    private const val CONTEXT = "crash.trace"

    internal var clientFactory: (CoroutineScope) -> NostrClient = AmberDesktop::newClient
    internal var fetchTimeoutMsOverride: Long? = null
    internal var publishTimeoutSecondsOverride: Long? = null

    internal fun resetForTest() {
        clientFactory = AmberDesktop::newClient
        fetchTimeoutMsOverride = null
        publishTimeoutSecondsOverride = null
    }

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
        val wraps = wrapsForRecipient(
            NIP17Factory().createMessageNIP17(template, signer).wraps,
            DEVELOPER_HEX_KEY,
        )
        val clientScope = CoroutineScope(
            AmberDesktop.applicationIOScope.coroutineContext +
                SupervisorJob(AmberDesktop.applicationIOScope.coroutineContext[Job]),
        )
        val client = clientFactory(clientScope)
        return try {
            client.connect()
            val relays = resolveDeveloperRelays(client)
            if (relays.isEmpty()) {
                AmberLogger.e("CrashReporter", "Could not resolve developer DM inbox relays")
                return false
            }
            val publishTimeoutSeconds = publishTimeoutSecondsOverride
                ?: if (SettingsStore.settings.value.torMode != TorMode.DISABLED) {
                    TOR_PUBLISH_TIMEOUT_SECONDS
                } else {
                    PUBLISH_TIMEOUT_SECONDS
                }
            val accepted = wraps
                .map {
                    client.publishAndConfirm(
                        event = it,
                        relayList = relays,
                        timeoutInSeconds = publishTimeoutSeconds,
                        untilFirstAccept = true,
                    )
                }
                .any { it }
            if (accepted) dismiss()
            accepted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AmberLogger.e("CrashReporter", "Failed to send the crash report", e)
            false
        } finally {
            client.close()
            clientScope.cancel()
        }
    }

    internal fun isAllowedDeveloperRelay(url: NormalizedRelayUrl, allowOnion: Boolean): Boolean {
        val host = LocalRelays.hostOf(url.url) ?: return false
        if (PrivateHosts.isLocalOrPrivateHost(host)) return false
        if (!allowOnion && PrivateHosts.isOnionHost(host)) return false
        return true
    }

    internal fun discoveryRelaysFor(
        configured: List<NormalizedRelayUrl>,
        allowOnion: Boolean,
    ): Set<NormalizedRelayUrl> = configured
        .filter { allowOnion || !LocalRelays.isOnion(it.url) }
        .ifEmpty { DesktopSettings().normalizedProfileRelays() }
        .toSet()

    private suspend fun resolveDeveloperRelays(client: NostrClient): Set<NormalizedRelayUrl> {
        val settings = SettingsStore.settings.value
        val allowOnion = settings.torMode != TorMode.DISABLED
        val discoveryRelays = discoveryRelaysFor(settings.normalizedProfileRelays(), allowOnion)
        val timeoutMs = fetchTimeoutMsOverride ?: if (allowOnion) TOR_FETCH_TIMEOUT_MS else FETCH_TIMEOUT_MS
        return resolveDmInboxRelays(
            pubKey = DEVELOPER_HEX_KEY,
            discoveryRelays = discoveryRelays,
            isAllowedUrl = { isAllowedDeveloperRelay(it, allowOnion) },
            fetch = { relays, filter -> fetchEventsFromRelays(client, relays, filter, timeoutMs) },
        )
    }

    private suspend fun fetchEventsFromRelays(
        client: NostrClient,
        relays: Set<NormalizedRelayUrl>,
        filter: Filter,
        timeoutMs: Long,
    ): List<Event> = coroutineScope {
        relays.map { relay ->
            async {
                try {
                    client.fetchAll(relay, listOf(filter), timeoutMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }.awaitAll().flatten()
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
