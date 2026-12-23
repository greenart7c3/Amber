package com.greenart7c3.nostrsigner.desktop.core

import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal enum class NotifierPlatform {
    LINUX,
    WINDOWS,
    MAC,
    OTHER,
}

internal class NotifierBackend(
    val platform: NotifierPlatform = detectPlatform(),
    val runCommand: (List<String>) -> Boolean = { cmd -> execCommand(cmd) },
    val gdbus: (String, String, String, Array<out String>) -> String? = ::execGdbus,
    val readProcCmdline: (Long) -> String = { pid -> File("/proc/$pid/cmdline").readText() },
    val xdgConfigHome: () -> String? = { System.getenv("XDG_CONFIG_HOME") },
    val userHome: () -> String = { System.getProperty("user.home") },
    val startNotifySend: (List<String>) -> Process = { cmd ->
        ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    },
    val dbusShow: (String, String, String, List<Pair<String, String>>, Int, Long, (String) -> Unit) -> Long = DbusNotifications::show,
    val dbusClose: (Long) -> Boolean = DbusNotifications::close,
    val windowsShow: (String, String, List<Pair<String, String>>, (String) -> Unit) -> () -> Unit = WindowsToasts::show,
    val macShow: (String, String, List<Pair<String, String>>, String, (String) -> Unit) -> () -> Unit = MacNotifications::show,
    val macUsable: () -> Boolean = MacNotifications::usable,
    val macAuthorized: () -> Boolean = { MacNotifications.authorized() },
) {
    companion object {
        private fun detectPlatform(): NotifierPlatform {
            val os = System.getProperty("os.name").lowercase()
            return when {
                os.contains("linux") || os.contains("nix") || os.contains("nux") -> NotifierPlatform.LINUX
                os.contains("win") -> NotifierPlatform.WINDOWS
                os.contains("mac") -> NotifierPlatform.MAC
                else -> NotifierPlatform.OTHER
            }
        }

        private fun execGdbus(dest: String, path: String, method: String, args: Array<out String>): String? {
            val process = ProcessBuilder(
                listOf("gdbus", "call", "--session", "--dest", dest, "--object-path", path, "--method", method) + args,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val reply = process.inputStream.bufferedReader().use { it.readText() }
            return if (process.waitFor(4, TimeUnit.SECONDS) && process.exitValue() == 0) reply else null
        }

        private fun execCommand(command: List<String>): Boolean = try {
            val process = ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            !process.waitFor(4, TimeUnit.SECONDS) || process.exitValue() == 0
        } catch (e: Exception) {
            AmberLogger.d("Notifier", "notification command failed: ${command.firstOrNull()} — ${e.message}")
            false
        }
    }
}

object Notifier {
    internal var backend: NotifierBackend = NotifierBackend()

    internal fun resetForTest() {
        backend = NotifierBackend()
        omarchyShellDir = null
    }
    data class Action(val key: String, val label: String, val onInvoke: () -> Unit)

    class Notification internal constructor(
        tracked: Boolean = true,
        internal val dbusId: Long? = null,
        private val withdraw: () -> Unit,
    ) {
        private val withdrawn = AtomicBoolean(false)

        init {
            if (tracked) open += this
        }

        fun close() {
            if (open.remove(this) && withdrawn.compareAndSet(false, true)) withdrawals.execute(withdraw)
        }

        internal fun closeOnCallingThread() {
            if (open.remove(this) && withdrawn.compareAndSet(false, true)) runCatching(withdraw)
        }

        internal fun dismissForReplacement() {
            open.remove(this)
            if (withdrawn.compareAndSet(false, true)) runCatching(withdraw)
        }
    }

    private val withdrawals = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amber-notify-close").apply { isDaemon = true }
    }

    private val open: MutableSet<Notification> = ConcurrentHashMap.newKeySet<Notification>().also { open ->
        Runtime.getRuntime().addShutdownHook(Thread({ open.toList().forEach { it.closeOnCallingThread() } }, "amber-notify-shutdown"))
    }

    fun notify(
        title: String,
        message: String,
        actions: List<Action> = emptyList(),
        tracked: Boolean = true,
        replaceKey: String? = null,
        replaces: Notification? = null,
        onActivate: (() -> Unit)? = null,
    ): Notification? = when (backend.platform) {
        NotifierPlatform.LINUX -> linux(title, message, actions, onActivate, tracked, replaces)
        NotifierPlatform.WINDOWS -> if (actions.isEmpty() && onActivate == null) null else windows(title, message, actions, onActivate, tracked, replaces)
        NotifierPlatform.MAC -> if (actions.isEmpty() && onActivate == null) null else mac(title, message, actions, onActivate, tracked, replaceKey)
        NotifierPlatform.OTHER -> null
    }

    fun nativeButtons(): Boolean = when (backend.platform) {
        NotifierPlatform.LINUX -> linuxDaemonShowsButtons()
        NotifierPlatform.WINDOWS -> true
        NotifierPlatform.MAC -> backend.macUsable() && backend.macAuthorized()
        NotifierPlatform.OTHER -> false
    }

    private fun mac(
        title: String,
        message: String,
        actions: List<Action>,
        onActivate: (() -> Unit)?,
        tracked: Boolean,
        replaceKey: String?,
    ): Notification? = try {
        val identifier = replaceKey?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val close = backend.macShow(title, message, actions.map { it.key to it.label }, identifier) { key ->
            if (key == MacNotifications.DEFAULT_ACTION) onActivate?.invoke() else actions.firstOrNull { it.key == key }?.onInvoke?.invoke()
        }
        Notification(tracked = tracked, withdraw = close)
    } catch (e: Throwable) {
        AmberLogger.d("Notifier", "macOS notification failed: ${e.message}")
        null
    }

    private fun windows(
        title: String,
        message: String,
        actions: List<Action>,
        onActivate: (() -> Unit)?,
        tracked: Boolean,
        replaces: Notification?,
    ): Notification? = try {
        replaces?.dismissForReplacement()
        val close = backend.windowsShow(title, message, actions.map { it.key to it.label }) { key ->
            if (key == WindowsToasts.DEFAULT_ACTION) onActivate?.invoke() else actions.firstOrNull { it.key == key }?.onInvoke?.invoke()
        }
        Notification(tracked = tracked, withdraw = close)
    } catch (e: Throwable) {
        AmberLogger.d("Notifier", "Windows toast failed: ${e.message}")
        null
    }

    private fun linux(
        title: String,
        message: String,
        actions: List<Action>,
        onActivate: (() -> Unit)?,
        tracked: Boolean,
        replaces: Notification?,
    ): Notification? {
        val actionable = when {
            actions.isNotEmpty() || (onActivate != null && tracked) ->
                dbusWithActions(title, message, actions, onActivate, tracked, replaces) ?: notifySendWithActions(title, message, actions, onActivate, tracked)
            onActivate != null -> dbusWithActions(title, message, actions, onActivate, tracked = false, replaces = replaces)
            else -> null
        }
        return actionable ?: plainLinuxNotification(title, message)
    }

    private fun plainLinuxNotification(title: String, message: String): Notification? {
        val shown = run("notify-send", "-a", BuildVariant.appName, "-u", "normal", END_OF_OPTIONS, title, message) ||
            run(
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.Notifications",
                "--object-path", "/org/freedesktop/Notifications",
                "--method", "org.freedesktop.Notifications.Notify",
                BuildVariant.appName, "0", "", title, message, "[]", "{}", "5000",
            )
        return if (shown) Notification(tracked = false) {} else null
    }

    private fun dbusWithActions(
        title: String,
        message: String,
        actions: List<Action>,
        onActivate: (() -> Unit)?,
        tracked: Boolean,
        replaces: Notification?,
    ): Notification? = try {
        val keys = buildList {
            if (onActivate != null) add("default" to "Open")
            actions.forEach { add(it.key to it.label) }
        }
        val timeoutMs = if (tracked) ACTIONABLE_TIMEOUT_MS else INFORMATIONAL_TIMEOUT_MS
        val id = backend.dbusShow(
            BuildVariant.appName,
            title,
            message,
            keys,
            timeoutMs,
            replaces?.dbusId ?: 0L,
        ) { key ->
            if (key == "default") onActivate?.invoke() else actions.firstOrNull { it.key == key }?.onInvoke?.invoke()
        }
        Notification(tracked = tracked, dbusId = id) { withdraw(id, title) }
    } catch (e: Throwable) {
        AmberLogger.d("Notifier", "actionable D-Bus notification failed: ${e.message}")
        null
    }

    private fun withdraw(id: Long, title: String) {
        if (!backend.dbusClose(id)) {
            run(
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.Notifications",
                "--object-path", "/org/freedesktop/Notifications",
                "--method", "org.freedesktop.Notifications.CloseNotification",
                id.toString(),
            )
        }
        dismissOnOmarchy(title)
    }

    @Volatile
    private var omarchyShellDir: File? = null

    private fun dismissOnOmarchy(title: String) {
        val dir = omarchyShellDir ?: return
        omarchyDismissCommands(dir, title).firstOrNull { run(*it.toTypedArray()) }
    }

    internal fun omarchyDismissCommands(shellDir: File, title: String): List<List<String>> {
        if (title.length < OMARCHY_MIN_TITLE || title.startsWith("-")) return emptyList()
        return listOf(
            listOf("omarchy-shell", "-q", "notifications", "dismiss", title),
            listOf("qs", "ipc", "-p", shellDir.path, "call", "notifications", "dismiss", title),
        )
    }

    private const val ACTIONABLE_TIMEOUT_MS = 20_000
    private const val INFORMATIONAL_TIMEOUT_MS = 5_000
    private const val OMARCHY_MIN_TITLE = 3

    private const val END_OF_OPTIONS = "--"

    private fun notifySendWithActions(title: String, message: String, actions: List<Action>, onActivate: (() -> Unit)?, tracked: Boolean): Notification? = try {
        val command = mutableListOf(
            "notify-send",
            "-a",
            BuildVariant.appName,
            "-u",
            "normal",
            "-t",
            "20000",
            "--wait",
            "--print-id",
        )
        if (onActivate != null) command += "--action=default=Open"
        actions.forEach { command += "--action=${it.key}=${it.label}" }
        command += listOf(END_OF_OPTIONS, title, message)
        val process = backend.startNotifySend(command)
        val output = process.inputStream.bufferedReader()
        val id = AtomicLong(0)
        val posted = Notification(tracked = tracked) {
            process.destroy()
            id.get().takeIf { it > 0 }?.let { withdraw(it, title) }
        }

        if (process.waitFor(500, TimeUnit.MILLISECONDS)) {
            if (process.exitValue() == 0) posted else null
        } else {
            Thread {
                runCatching {
                    val first = output.readLine()?.trim()
                    val action = if (first?.toLongOrNull() != null) {
                        id.set(first.toLong())
                        output.readLine()?.trim()
                    } else {
                        first
                    }
                    if (action == "default") {
                        onActivate?.invoke()
                    } else {
                        actions.firstOrNull { it.key == action }?.onInvoke?.invoke()
                    }
                }
            }.apply {
                isDaemon = true
                name = "amber-notify-action"
            }.start()
            posted
        }
    } catch (e: Exception) {
        AmberLogger.d("Notifier", "actionable notify-send failed: ${e.message}")
        null
    }

    private val daemonsWithoutButtons = setOf("mako", "dunst")

    fun linuxDaemonShowsButtons(): Boolean = try {
        val reply = gdbus("org.freedesktop.Notifications", "/org/freedesktop/Notifications", "org.freedesktop.Notifications.GetServerInformation")
        val name = reply?.let { Regex("""\('([^']*)'""").find(it) }?.groupValues?.get(1)?.lowercase()
        val omarchy = if (name == "quickshell") omarchyShell() else null
        omarchyShellDir = omarchy
        when (name) {
            null -> false
            "quickshell" -> omarchy != null
            else -> name !in daemonsWithoutButtons
        }
    } catch (e: Exception) {
        AmberLogger.d("Notifier", "notification daemon lookup failed: ${e.message}")
        omarchyShellDir = null
        false
    }

    private fun omarchyShell(): File? {
        val reply = gdbus("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus.GetConnectionUnixProcessID", "org.freedesktop.Notifications")
        val pid = reply?.let { parsePidReply(it) } ?: return null
        val argv = backend.readProcCmdline(pid).split('\u0000').filter { it.isNotEmpty() }
        val configDir = quickshellConfigDir(argv, backend.xdgConfigHome(), backend.userHome()) ?: return null
        return configDir.takeIf { drawsOmarchyButtons(it) }
    }

    internal fun parsePidReply(reply: String): Long? = Regex("""\(uint32 (\d+),\)""").find(reply)?.groupValues?.get(1)?.toLongOrNull()

    internal fun quickshellConfigDir(argv: List<String>, xdgConfigHome: String?, home: String): File? {
        val configRoot = File(xdgConfigHome?.takeIf { it.isNotBlank() } ?: "$home/.config", "quickshell")
        fun valueOf(vararg flags: String): String? {
            argv.forEachIndexed { i, arg ->
                flags.forEach { flag ->
                    if (arg == flag) return argv.getOrNull(i + 1)
                    if (arg.startsWith("$flag=")) return arg.substringAfter('=')
                }
            }
            return null
        }
        valueOf("-p", "--path")?.let { return File(it) }
        valueOf("-c", "--config")?.let { return File(configRoot, it) }
        return configRoot
    }

    internal fun drawsOmarchyButtons(configDir: File): Boolean = File(configDir, "plugins/notifications/DeedButton.qml").isFile

    private fun gdbus(dest: String, path: String, method: String, vararg args: String): String? = backend.gdbus(dest, path, method, args)

    internal fun tryCommand(command: List<String>): Boolean = run(*command.toTypedArray())

    private fun run(vararg command: String): Boolean = backend.runCommand(command.toList())
}
