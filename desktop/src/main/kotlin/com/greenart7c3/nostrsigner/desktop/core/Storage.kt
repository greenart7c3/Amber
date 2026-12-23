package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.RELAY_AUTH_KIND
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.isAllRelaysGrant
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val ENC_MARKER = "AMBERENC2:"

private const val ENC_MARKER_V3 = "AMBERENC3:"

internal object StoreGenerations {
    internal var storeFor: (String) -> PasswordStore = { context -> OsCredentialStore(account = "store-generation:$context") }

    private val lastSeenGeneration = ConcurrentHashMap<String, Long>()

    @Volatile private var warnedUnavailable = false

    fun expected(context: String): Long? = storeFor(context).load()?.toLongOrNull()

    fun next(context: String): Long = (lastSeenGeneration[context] ?: expected(context) ?: 0L) + 1

    fun accepted(context: String, generation: Long, expected: Long?) {
        lastSeenGeneration[context] = generation
        if ((expected ?: 0L) < generation) record(context, generation)
    }

    fun record(context: String, generation: Long) {
        lastSeenGeneration[context] = generation
        if (!storeFor(context).store(generation.toString()) && !warnedUnavailable) {
            warnedUnavailable = true
            AmberLogger.e("Storage", "The credential store is unavailable; encrypted files are not rollback-protected")
        }
    }

    fun forget(context: String) {
        lastSeenGeneration.remove(context)
        storeFor(context).delete()
    }
}

private fun atomicWrite(file: File, payload: String) {
    AppDirs.writeAtomically(file, payload.toByteArray(Charsets.UTF_8))
}

private inline fun <reified T> readJson(file: File, backup: File? = null): T? {
    if (!file.exists()) return null
    try {
        return AmberJson.decode<T>(file.readText())
    } catch (e: Exception) {
        val moved = AppDirs.quarantine(file)
        AmberLogger.e("Storage", "Failed to read ${file.name}; kept it as ${moved?.name}", e)
    }
    if (backup == null || !backup.exists()) return null
    return try {
        val raw = backup.readText()
        AmberJson.decode<T>(raw).also {
            atomicWrite(file, raw)
            AmberLogger.i("Storage", "Restored ${file.name} from ${backup.name}")
        }
    } catch (e: Exception) {
        AmberLogger.e("Storage", "Backup ${backup.name} is unreadable too", e)
        null
    }
}

private inline fun <reified T> writeJson(file: File, value: T, backup: File? = null) = writeJsonText(file, AmberJson.encodePretty(value), backup)

private fun writeJsonText(file: File, json: String, backup: File?) {
    if (backup != null && file.exists()) AppDirs.writeAtomically(backup, file.readBytes())
    atomicWrite(file, json)
}

private inline fun <reified T> readSecure(
    file: File,
    context: String,
    rollbackProtected: Boolean = false,
    onLocked: () -> Unit = {},
): T? {
    if (!file.exists()) return null
    return try {
        AmberJson.decode<T>(storeJson(file, context, rollbackProtected))
    } catch (_: DesktopKeyStore.LockedException) {
        onLocked()
        AmberLogger.e("Storage", "Cannot read ${file.name} while the key store is locked")
        null
    } catch (e: Exception) {
        val moved = AppDirs.quarantine(file)
        AmberLogger.e("Storage", "Failed to read ${file.name}; kept it as ${moved?.name}", e)
        null
    }
}

private fun storeJson(file: File, context: String, rollbackProtected: Boolean): String {
    val raw = file.readText()
    return when {
        rollbackProtected && raw.startsWith(ENC_MARKER_V3) -> rollbackProtectedJson(file, raw.substring(ENC_MARKER_V3.length), context)
        rollbackProtected && raw.startsWith(ENC_MARKER) -> throw SecurityException("Refusing an encrypted ${file.name} without a generation header")
        raw.startsWith(ENC_MARKER) -> DesktopKeyStore.decryptString(requireBoundPayload(raw.substring(ENC_MARKER.length)), context)
        PassphraseLock.isEnabled() -> throw SecurityException("Refusing an unbound ${file.name} while a passphrase lock is set")
        else -> raw
    }
}

private fun generationBoundContext(context: String, generation: Long) = "$context#$generation"

private fun rollbackProtectedJson(file: File, rest: String, context: String): String {
    val generation = rest.substringBefore(':').toLongOrNull() ?: throw SecurityException("Malformed generation header")
    val decrypted = DesktopKeyStore.decryptString(requireBoundPayload(rest.substringAfter(':')), generationBoundContext(context, generation))
    val expected = StoreGenerations.expected(context)
    if (expected != null && generation < expected) {
        throw SecurityException("${file.name} is generation $generation, older than the last one written ($expected): refusing a rolled-back copy")
    }
    StoreGenerations.accepted(context, generation, expected)
    return decrypted
}

private fun requireBoundPayload(payload: String): String {
    if (!DesktopKeyStore.isBound(payload)) throw SecurityException("Unbound payload under the bound header")
    return payload
}

private inline fun <reified T> writeSecure(file: File, value: T, context: String, rollbackProtected: Boolean = false): Boolean = writeSecureText(file, { AmberJson.encodePretty(value) }, context, rollbackProtected)

private fun writeSecureText(file: File, encode: () -> String, context: String, rollbackProtected: Boolean): Boolean {
    val encrypt = PassphraseLock.isEnabled()
    if (encrypt && !DesktopMasterKey.isMasterKeyAvailable()) {
        AmberLogger.e("Storage", "Refusing to write ${file.name} while the key store is locked")
        return false
    }
    val json = encode()
    when {
        !encrypt -> atomicWrite(file, json)
        rollbackProtected -> {
            val generation = StoreGenerations.next(context)
            atomicWrite(file, "$ENC_MARKER_V3$generation:" + DesktopKeyStore.encryptString(json, generationBoundContext(context, generation)))
            StoreGenerations.record(context, generation)
        }
        else -> atomicWrite(file, ENC_MARKER + DesktopKeyStore.encryptString(json, context))
    }
    return true
}

object AmberLogger {
    fun d(tag: String, message: String) {
        if (System.getenv("AMBER_DEBUG") != null) println("D/$tag: $message")
    }

    fun i(tag: String, message: String) {
        println("I/$tag: $message")
    }

    fun e(tag: String, message: String, e: Throwable? = null) {
        System.err.println("E/$tag: $message")
        e?.printStackTrace()
    }
}

internal fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

class AppLookup(private val apps: StateFlow<List<AppWithPermissions>>) {
    fun getByKey(key: String): AppWithPermissions? = apps.value.firstOrNull { it.app.key == key }

    fun getBySecret(secret: String): AppWithPermissions? = apps.value.firstOrNull { constantTimeEquals(it.app.secret, secret) && it.app.useSecret }

    fun socketAppsBySecretHash(hash: String): List<AppWithPermissions> = apps.value.filter { it.app.isLocalSocket && constantTimeEquals(it.app.socketSecretHash, hash) }

    fun activeSocketAppBySecretHash(hash: String): AppWithPermissions? = socketAppsBySecretHash(hash).firstOrNull { !it.app.isExpired() }

    fun getPermission(key: String, type: String, kind: Int? = null): AppPermissionRecord? = getByKey(key)?.permissions?.firstOrNull {
        it.type == type && it.kind == kind
    }

    fun getRelayAuthPermission(key: String, relayHost: String): AppPermissionRecord? {
        val grants = getByKey(key)?.permissions?.filter { it.type == SignerType.SIGN_EVENT.toString() && it.kind == RELAY_AUTH_KIND }.orEmpty()
        return grants.firstOrNull { relayHost.isNotEmpty() && it.relay == relayHost } ?: grants.firstOrNull { isAllRelaysGrant(it.relay) }
    }
}

class AccountStore private constructor(
    val npub: String,
    skipDiskRead: Boolean,
    private val flushDebounceMs: Long = FLUSH_DEBOUNCE_MS,
) {
    constructor(
        npub: String,
        flushDebounceMs: Long = FLUSH_DEBOUNCE_MS,
    ) : this(npub, skipDiskRead = false, flushDebounceMs = flushDebounceMs)
    private val dir = AppDirs.accountDir(npub)
    private val appsFile = File(dir, "applications.json")
    private val historyFile = File(dir, "history.json")
    private val logsFile = File(dir, "logs.json")

    private var hitLockOnLoad = skipDiskRead

    internal val loadedWhileLocked: Boolean
        get() = hitLockOnLoad

    val apps = MutableStateFlow(
        if (skipDiskRead) {
            emptyList()
        } else {
            readSecure<List<AppWithPermissions>>(appsFile, cipherContext(appsFile), rollbackProtected = true, onLocked = { hitLockOnLoad = true }) ?: emptyList()
        },
    )
    val history = MutableStateFlow(
        if (skipDiskRead) {
            emptyList()
        } else {
            readSecure<List<HistoryRecord>>(historyFile, cipherContext(historyFile), onLocked = { hitLockOnLoad = true }) ?: emptyList()
        },
    )
    val logs = MutableStateFlow(
        if (skipDiskRead) {
            emptyList()
        } else {
            readSecure<List<LogRecord>>(logsFile, cipherContext(logsFile), onLocked = { hitLockOnLoad = true }) ?: emptyList()
        },
    )

    private var historyDirty = false
    private var logsDirty = false
    private var flushQueued = false

    init {
        if (!skipDiskRead) liveStores.add(this)
    }

    internal fun detach() {
        liveStores.remove(this)
    }

    val lookup = AppLookup(apps)

    private fun cipherContext(file: File) = "$npub/${file.name}"

    @Synchronized
    fun upsert(app: AppWithPermissions) {
        apps.value = apps.value.filter { it.app.key != app.app.key } + app
        writeSecure(appsFile, apps.value, cipherContext(appsFile), rollbackProtected = true)
        LocalBunkerRelay.invalidateApprovedSenders()
    }

    @Synchronized
    fun deleteExpiredApps(now: Long = TimeUtils.now()): Int {
        val expired = apps.value.filter { it.app.isExpired(now) }.map { it.app.key }.toSet()
        if (expired.isEmpty()) return 0
        apps.value = apps.value.filter { it.app.key !in expired }
        history.value = history.value.filter { it.appKey !in expired }
        writeSecure(appsFile, apps.value, cipherContext(appsFile), rollbackProtected = true)
        writeHistoryIncludingVolatile()
        LocalBunkerRelay.invalidateApprovedSenders()
        return expired.size
    }

    @Synchronized
    fun delete(key: String) {
        apps.value = apps.value.filter { it.app.key != key }
        history.value = history.value.filter { it.appKey != key }
        writeSecure(appsFile, apps.value, cipherContext(appsFile), rollbackProtected = true)
        writeHistoryIncludingVolatile()
        LocalBunkerRelay.invalidateApprovedSenders()
    }

    private fun writeHistoryIncludingVolatile() {
        writeSecure(historyFile, history.value, cipherContext(historyFile))
        historyDirty = false
    }

    @Synchronized
    fun addHistory(record: HistoryRecord) {
        history.value = (history.value + record).takeLast(MAX_HISTORY)
        historyDirty = true
        scheduleVolatileFlushHoldingLock()
    }

    @Synchronized
    fun addLog(url: String, type: String, message: String) {
        AmberLogger.d("Amber", "$url: $message")
        logs.value = (logs.value + LogRecord(url, type, message, System.currentTimeMillis())).takeLast(MAX_LOGS)
        logsDirty = true
        scheduleVolatileFlushHoldingLock()
    }

    private fun scheduleVolatileFlushHoldingLock() {
        if (flushQueued) return
        flushQueued = true
        flushScheduler.schedule({ runCatching { flushVolatile() } }, flushDebounceMs, TimeUnit.MILLISECONDS)
    }

    fun flushVolatile() = synchronized(this) {
        if (historyDirty && runCatching { writeSecure(historyFile, history.value, cipherContext(historyFile)) }.getOrDefault(false)) historyDirty = false
        if (logsDirty && runCatching { writeSecure(logsFile, logs.value, cipherContext(logsFile)) }.getOrDefault(false)) logsDirty = false
        flushQueued = false
    }

    @Synchronized
    fun clearLogs() {
        logs.value = emptyList()
        writeSecure(logsFile, logs.value, cipherContext(logsFile))
        logsDirty = false
    }

    @Synchronized
    fun rewriteAll() {
        writeSecure(appsFile, apps.value, cipherContext(appsFile), rollbackProtected = true)
        writeSecure(historyFile, history.value, cipherContext(historyFile))
        writeSecure(logsFile, logs.value, cipherContext(logsFile))
        historyDirty = false
        logsDirty = false
    }

    fun deleteAllFiles() {
        liveStores.remove(this)
        dir.deleteRecursively()
        StoreGenerations.forget(cipherContext(appsFile))
        LocalBunkerRelay.invalidateApprovedSenders()
    }

    companion object {
        internal fun lockedEmpty(npub: String): AccountStore = AccountStore(npub, skipDiskRead = true)
        private const val MAX_HISTORY = 1000
        private const val MAX_LOGS = 1000
        private const val FLUSH_DEBOUNCE_MS = 500L

        private val flushScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "amber-store-flush").apply { isDaemon = true }
        }

        private val liveStores: MutableSet<AccountStore> = Collections.newSetFromMap(ConcurrentHashMap())

        init {
            runCatching {
                Runtime.getRuntime().addShutdownHook(Thread({ drainVolatile() }, "amber-store-flush"))
            }
        }

        private fun drainVolatile() {
            liveStores.forEach { runCatching { it.flushVolatile() } }
        }
    }
}

object SettingsStore {
    private val file = File(AppDirs.dataDir, "settings.json")
    val settings = MutableStateFlow(readJson<DesktopSettings>(file) ?: DesktopSettings())

    @Synchronized
    fun update(transform: (DesktopSettings) -> DesktopSettings) {
        settings.value = transform(settings.value)
        writeJson(file, settings.value)
    }
}

object AccountsStore {
    private val file = File(AppDirs.dataDir, "accounts.json")

    private val backup = File(AppDirs.dataDir, "accounts.json.bak")
    val accounts = MutableStateFlow(readJson<List<AccountRecord>>(file, backup) ?: emptyList())

    @Synchronized
    internal fun reload() {
        accounts.value = readJson<List<AccountRecord>>(file, backup) ?: emptyList()
    }

    @Synchronized
    fun upsert(record: AccountRecord) {
        accounts.value = accounts.value.filter { it.npub != record.npub } + record
        writeJson(file, accounts.value, backup)
    }

    @Synchronized
    fun delete(npub: String) {
        accounts.value = accounts.value.filter { it.npub != npub }
        writeJson(file, accounts.value)
        dropDeletedKeysFromBackup()
    }

    private fun dropDeletedKeysFromBackup() {
        AppDirs.writeAtomically(backup, file.readBytes())
    }

    fun get(npub: String): AccountRecord? = accounts.value.firstOrNull { it.npub == npub }

    @Synchronized
    fun update(npub: String, transform: (AccountRecord) -> AccountRecord) {
        val current = get(npub) ?: return
        upsert(transform(current))
    }
}
