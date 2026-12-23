package com.greenart7c3.nostrsigner.desktop.core

import java.awt.Desktop
import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

internal class UriLaunchBackend(
    val isLinux: Boolean = System.getProperty("os.name").lowercase().let { it.contains("linux") || it.contains("nix") || it.contains("nux") },
    val isMac: Boolean = System.getProperty("os.name").lowercase().contains("mac"),
    val isDebug: Boolean = BuildVariant.isDebug,
    val dataDir: () -> File = { AppDirs.dataDir },
    val env: (String) -> String? = System::getenv,
    val userHome: () -> String = { System.getProperty("user.home") },
    val userDir: () -> String? = { System.getProperty("user.dir") },
    val procCmdline: () -> String? = {
        runCatching {
            String(Files.readAllBytes(Path.of("/proc/self/cmdline")), Charsets.UTF_8)
                .split('\u0000')
                .firstOrNull { it.isNotBlank() }
        }.getOrNull()
    },
    val runCommand: (List<String>) -> Int = { cmd -> ProcessBuilder(cmd).start().waitFor() },
    val clock: () -> Long = System::currentTimeMillis,
    val minForwardIntervalMs: Long = 500L,
    val registerMacUriHandler: ((String) -> Unit) -> Unit = { onUri ->
        if (Desktop.isDesktopSupported()) {
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.APP_OPEN_URI)) {
                desktop.setOpenURIHandler { event -> onUri(event.uri.toString()) }
            }
        }
    },
)

private var uriLockFile: FileChannel? = null
private var uriInstanceLock: java.nio.channels.FileLock? = null

@Volatile
private var uriIpcServer: ServerSocketChannel? = null

@Volatile
private var uriLastForwardAt = 0L

internal fun resetUriLaunchForTest() {
    runCatching { uriInstanceLock?.release() }
    runCatching { uriLockFile?.close() }
    uriInstanceLock = null
    uriLockFile = null
    runCatching { uriIpcServer?.close() }
    uriIpcServer = null
    uriLastForwardAt = 0L
    UriLaunch.runtimeDirOverride = null
    UriLaunch.pending.value = null
    UriLaunch.backend = UriLaunchBackend()
}

object UriLaunch {
    private const val PREFIX = "nostrconnect://"
    private val SOCKET_NAME = "amber${BuildVariant.suffix}-nostrconnect.sock"
    private val HANDLER_DESKTOP_FILE = "amber${BuildVariant.suffix}-nostrconnect.desktop"

    internal var backend: UriLaunchBackend = UriLaunchBackend()

    val isLinux: Boolean get() = backend.isLinux

    val isMac: Boolean get() = backend.isMac

    val pending = MutableStateFlow<String?>(null)

    internal const val SHOW_MESSAGE = "amber:show"

    val showRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun extract(args: Array<String>): String? = args.firstOrNull { it.startsWith(PREFIX) }

    private val FORWARD_FILE_NAME = "amber${BuildVariant.suffix}-nostrconnect.forward"

    fun readForwardedUri(): String? = runCatching {
        val file = Path.of(xdgRuntimeDir(), FORWARD_FILE_NAME).toFile()
        val uri = if (file.exists()) file.readText().trim() else ""
        if (file.exists()) file.delete()
        if (uri.startsWith(PREFIX)) uri else null
    }.getOrNull()

    internal var runtimeDirOverride: String? = null

    private fun xdgRuntimeDir(): String = runtimeDirOverride
        ?: backend.env("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }
        ?: backend.dataDir().absolutePath

    fun tryAcquireSingleInstance(): Boolean {
        val dir = backend.dataDir().apply { mkdirs() }
        return runCatching {
            val channel = FileChannel.open(
                Path.of(dir.absolutePath, "amber.lock"),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
            )
            AppDirs.restrictToOwner(File(dir, "amber.lock"))
            val lock = channel.tryLock()
            if (lock == null) {
                runCatching { channel.close() }
                false
            } else {
                uriLockFile = channel
                uriInstanceLock = lock
                true
            }
        }.getOrDefault(false)
    }

    fun installMacOpenUriHandler() {
        if (!isMac) return
        runCatching {
            backend.registerMacUriHandler { uri ->
                if (uri.startsWith(PREFIX)) pending.value = uri
            }
        }.onFailure {
            AmberLogger.d("UriLaunch", "Could not install the macOS URI handler: ${it.message}")
        }
    }

    fun askRunningInstanceToShow(): Boolean = send(SHOW_MESSAGE)

    fun forwardToRunningInstance(uri: String): Boolean = send(uri)

    private fun send(message: String): Boolean = runCatching {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(UnixDomainSocketAddress.of(socketPath()))
            channel.write(ByteBuffer.wrap(message.toByteArray(Charsets.UTF_8)))
            true
        }
    }.getOrDefault(false)

    fun startIpcServer() {
        if (!isLinux) return
        val server = runCatching { ServerSocketChannel.open(StandardProtocolFamily.UNIX) }.getOrNull() ?: return
        val bound = runCatching {
            val path = socketPath()
            Files.deleteIfExists(path)
            server.bind(UnixDomainSocketAddress.of(path))
            runCatching { Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------")) }
        }.isSuccess
        if (!bound) {
            runCatching { server.close() }
            return
        }
        uriIpcServer = server
        Thread {
            runCatching {
                server.use {
                    while (true) {
                        val client = server.accept() ?: continue
                        if (!isSameUser(client)) {
                            AmberLogger.i("UriLaunch", "Dropped a forwarded URI from another OS user")
                            runCatching { client.close() }
                            continue
                        }
                        readForwardedMessage(client)
                        runCatching { client.close() }
                    }
                }
            }
        }.apply {
            isDaemon = true
            name = "amber-uri-ipc"
        }.start()
    }

    private fun isSameUser(client: SocketChannel): Boolean = isSameUserPeer(client, socketPath())

    private const val MAX_FORWARDED_MESSAGE_BYTES = 64 * 1024

    private fun readForwardedMessage(client: SocketChannel) {
        val buffer = ByteBuffer.allocate(MAX_FORWARDED_MESSAGE_BYTES)
        while (runCatching { client.read(buffer) }.getOrDefault(-1) > 0) {
            if (buffer.position() >= buffer.capacity()) break
        }
        val uri = String(buffer.array(), 0, buffer.position(), Charsets.UTF_8).trim()
        when {
            uri == SHOW_MESSAGE -> showRequests.tryEmit(Unit)
            uri.startsWith(PREFIX) -> forward(uri)
        }
    }

    private fun forward(uri: String) {
        if (pending.value != null) {
            AmberLogger.d("UriLaunch", "Ignored a forwarded URI; one is already pending")
            return
        }
        val now = backend.clock()
        if (now - uriLastForwardAt < backend.minForwardIntervalMs) {
            AmberLogger.d("UriLaunch", "Ignored a forwarded URI; too soon after the previous one")
            return
        }
        uriLastForwardAt = now
        pending.value = uri
    }

    fun registerSchemeHandler() {
        if (!SchemeHandlerPolicy.shouldRegister(linux = isLinux, debug = backend.isDebug)) return
        runCatching {
            val exe = handlerExecutable() ?: return
            val appsDir = xdgAppsDir().apply { mkdirs() }
            val entry = File(appsDir, HANDLER_DESKTOP_FILE)
            entry.writeText(desktopEntry(exe))
            backend.runCommand(listOf("xdg-mime", "default", HANDLER_DESKTOP_FILE, "x-scheme-handler/nostrconnect"))
            runCatching {
                backend.runCommand(listOf("update-desktop-database", appsDir.absolutePath))
            }
            AmberLogger.d("UriLaunch", "Registered nostrconnect:// handler: $entry -> $exe")
        }.onFailure {
            AmberLogger.d("UriLaunch", "Scheme registration failed: ${it.message}")
        }
    }

    internal fun handlerExecutable(): String? {
        val commandLine = currentCommandLine() ?: return null
        if (File(commandLine).name != "java") return SchemeHandlerPolicy.resolvePackagedExecutable(commandLine)

        val projectDir = backend.userDir() ?: return null
        val gradlew = File(projectDir, "gradlew")
        if (!gradlew.exists()) return null
        val binDir = File(File(backend.userHome(), ".local"), "bin").apply { mkdirs() }
        val wrapper = File(binDir, "amber-desktop-dev")
        val forwardFile = Path.of(xdgRuntimeDir(), FORWARD_FILE_NAME)
        wrapper.writeText(
            "#!/bin/sh\n" +
                "# Generated by Amber; runs the desktop app from the dev project.\n" +
                "# gradle cannot take the URI as an argument, so drop it into the\n" +
                "# forward file for the second JVM to pick up.\n" +
                $$"[ -n \"$1\" ] && printf '%s' \"$1\" > " + shellQuote(forwardFile.toString()) + "\n" +
                "cd " + shellQuote(projectDir) + " && exec " + shellQuote(gradlew.absolutePath) + " --quiet :desktop:run\n",
        )
        runCatching { wrapper.setExecutable(true) }
        return wrapper.absolutePath
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    internal fun xdgAppsDir(): File {
        val dataHome = backend.env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            ?: File(File(backend.userHome(), ".local"), "share").absolutePath
        return File(dataHome, "applications")
    }

    internal fun desktopEntry(exePath: String): String = """
        [Desktop Entry]
        Type=Application
        Name=${BuildVariant.appName}
        NoDisplay=true
        Exec=${DesktopEntryEscaping.quoteForDesktopEntry(exePath)} %u
        MimeType=x-scheme-handler/nostrconnect;
    """.trimIndent() + "\n"

    private fun currentCommandLine(): String? = backend.env("APPIMAGE")?.takeIf { it.isNotBlank() } ?: backend.procCmdline()

    private fun socketPath(): Path = Path.of(xdgRuntimeDir(), SOCKET_NAME)
}

internal object SchemeHandlerPolicy {
    private const val SKIP_HANDLER_REGISTRATION_PROPERTY = "amber.skipUriHandlerRegistration"

    private const val NIX_STORE_PREFIX = "/nix/store/"

    fun shouldRegister(
        linux: Boolean,
        debug: Boolean,
        debugUriHandler: Boolean = System.getProperty("amber.uriHandler").toBoolean(),
        skipRegistration: Boolean = System.getProperty(SKIP_HANDLER_REGISTRATION_PROPERTY).toBoolean(),
    ): Boolean {
        if (!linux || skipRegistration) return false
        return !debug || debugUriHandler
    }

    fun resolvePackagedExecutable(commandLine: String): String? {
        val normalized = normalizePosixPath(commandLine)
        if (normalized.substringAfterLast('/') == "java") return null
        if (normalized.startsWith(NIX_STORE_PREFIX)) return null
        return commandLine
    }
}

object DesktopEntryEscaping {
    private const val EXEC_CHARS_REQUIRING_QUOTES = " \t\"'\\><~|&;$*?#()`"

    private const val EXEC_CHARS_BACKSLASHED_IN_QUOTES = "\"`$\\"

    internal fun quoteForDesktopEntry(value: String): String {
        val fields = value.replace("%", "%%")
        if (value.none { it in EXEC_CHARS_REQUIRING_QUOTES }) return escapeDesktopEntryString(fields)
        val quoted = buildString {
            append('"')
            fields.forEach { c ->
                if (c in EXEC_CHARS_BACKSLASHED_IN_QUOTES) append('\\')
                append(c)
            }
            append('"')
        }
        return escapeDesktopEntryString(quoted)
    }

    internal fun escapeDesktopEntryString(value: String): String {
        require(value.none { it == '\n' || it == '\r' }) { "a desktop-entry value cannot contain a line break" }
        return value.replace("\\", "\\\\")
    }

    internal fun unquoteDesktopEntryArg(raw: String): String {
        val string = raw.replace("\\\\", "\\")
        val unquoted = if (string.length >= 2 && string.startsWith('"') && string.endsWith('"')) {
            buildString {
                var i = 1
                while (i < string.length - 1) {
                    val c = string[i]
                    if (c == '\\' && i + 1 < string.length - 1 && string[i + 1] in EXEC_CHARS_BACKSLASHED_IN_QUOTES) {
                        append(string[i + 1])
                        i += 2
                    } else {
                        append(c)
                        i++
                    }
                }
            }
        } else {
            string
        }
        return unquoted.replace("%%", "%")
    }
}
