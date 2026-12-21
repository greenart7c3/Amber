package com.greenart7c3.nostrsigner.desktop.ui

import com.greenart7c3.nostrsigner.desktop.core.AmberLogger
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.FilenameFilter
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.freedesktop.portal.FileChooser")
@JvmSuppressWildcards
interface PortalFileChooser : DBusInterface {
    @DBusMemberName("OpenFile")
    fun openFile(
        parentWindow: String,
        title: String,
        options: Map<String, Variant<*>>,
    ): DBusPath

    @DBusMemberName("SaveFile")
    fun saveFile(
        parentWindow: String,
        title: String,
        options: Map<String, Variant<*>>,
    ): DBusPath
}

@DBusInterfaceName("org.freedesktop.portal.Request")
@JvmSuppressWildcards
interface PortalRequest : DBusInterface {
    @DBusMemberName("Response")
    class Response(
        path: String,
        val response: UInt32,
        val results: Map<String, Variant<*>>,
    ) : DBusSignal(path, response, results)
}

internal object FileChooser {
    private const val PORTAL_BUS = "org.freedesktop.portal.Desktop"
    private const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
    private const val TAG = "FileChooser"

    private val isLinux: Boolean
        get() = System.getProperty("os.name").lowercase().let {
            it.contains("linux") || it.contains("nix") || it.contains("nux")
        }

    suspend fun pickBackupFileToOpen(title: String): File? = if (isLinux) {
        pickViaPortalOrSwing(open = true, title = title, defaultFileName = "")
    } else {
        pickViaAwtDialog(open = true, title = title, defaultFileName = "")
    }

    suspend fun pickBackupFileToSave(title: String, defaultFileName: String): File? = if (isLinux) {
        pickViaPortalOrSwing(open = false, title = title, defaultFileName = defaultFileName)
    } else {
        pickViaAwtDialog(open = false, title = title, defaultFileName = defaultFileName)
    }

    private suspend fun pickViaPortalOrSwing(
        open: Boolean,
        title: String,
        defaultFileName: String,
    ): File? = try {
        withContext(Dispatchers.IO) { requestPortalFile(open, title, defaultFileName) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AmberLogger.d(TAG, "XDG portal file chooser unavailable, falling back to Swing: ${e.message}")
        pickViaSwingChooser(open, title, defaultFileName)
    }

    private suspend fun requestPortalFile(
        open: Boolean,
        title: String,
        defaultFileName: String,
    ): File? {
        DBusConnectionBuilder.forSessionBus().build().use { conn ->
            val token = "amber_" + UUID.randomUUID().toString().replace("-", "")
            val expectedPath = AtomicReference(expectedPortalRequestPath(conn.uniqueName, token))
            val deferred = CompletableDeferred<File?>()
            val handler = DBusSigHandler<PortalRequest.Response> { signal ->
                if (signal.path == expectedPath.get()) {
                    deferred.complete(extractFileFromPortalResponse(signal.response.toInt(), signal.results))
                }
            }
            conn.addSigHandler(PortalRequest.Response::class.java, handler)
            try {
                val returnedPath = invokePortalChooser(conn, open, title, defaultFileName, token)
                expectedPath.set(returnedPath.path)
                return deferred.await()
            } finally {
                runCatching { conn.removeSigHandler(PortalRequest.Response::class.java, handler) }
            }
        }
    }

    private fun invokePortalChooser(
        conn: DBusConnection,
        open: Boolean,
        title: String,
        defaultFileName: String,
        token: String,
    ): DBusPath {
        val portal = conn.getRemoteObject(PORTAL_BUS, PORTAL_PATH, PortalFileChooser::class.java)
        val options = buildMap<String, Variant<*>> {
            put("handle_token", Variant(token))
            put("modal", Variant(true))
            if (!open && defaultFileName.isNotBlank()) {
                put("current_name", Variant(defaultFileName))
            }
        }
        return if (open) {
            portal.openFile("", title, options)
        } else {
            portal.saveFile("", title, options)
        }
    }

    private suspend fun pickViaAwtDialog(
        open: Boolean,
        title: String,
        defaultFileName: String,
    ): File? = suspendCancellableCoroutine { cont ->
        SwingUtilities.invokeLater {
            val mode = if (open) FileDialog.LOAD else FileDialog.SAVE
            val dialog = FileDialog(null as Frame?, title, mode)
            if (open) {
                dialog.filenameFilter = FilenameFilter { _, name -> isBackupFilename(name) }
            } else if (defaultFileName.isNotBlank()) {
                dialog.file = defaultFileName
            }
            dialog.isVisible = true
            val chosen = if (dialog.directory != null && dialog.file != null) {
                File(dialog.directory, dialog.file)
            } else {
                null
            }
            dialog.dispose()
            if (cont.isActive) cont.resumeWith(Result.success(chosen))
        }
    }

    private suspend fun pickViaSwingChooser(
        open: Boolean,
        title: String,
        defaultFileName: String,
    ): File? = suspendCancellableCoroutine { cont ->
        SwingUtilities.invokeLater {
            val chooser = JFileChooser().apply {
                dialogTitle = title
                fileFilter = FileNameExtensionFilter("Amber Backup (*.jsonl, *.ncryptsec)", "jsonl", "ncryptsec")
                if (!open && defaultFileName.isNotBlank()) {
                    selectedFile = File(currentDirectory, defaultFileName)
                }
            }
            val result = if (open) chooser.showOpenDialog(null) else chooser.showSaveDialog(null)
            val chosen = if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
            if (cont.isActive) cont.resumeWith(Result.success(chosen))
        }
    }

    internal fun expectedPortalRequestPath(uniqueName: String, token: String): String {
        val sender = uniqueName.removePrefix(":").replace('.', '_')
        return "/org/freedesktop/portal/desktop/request/$sender/$token"
    }

    internal fun extractFileFromPortalResponse(
        responseCode: Int,
        results: Map<String, Variant<*>>,
    ): File? {
        if (responseCode != 0) return null
        val uris = results["uris"]?.value as? List<*> ?: return null
        val first = uris.firstOrNull() as? String ?: return null
        return decodeFileUri(first)
    }

    internal fun decodeFileUri(uri: String): File? = runCatching {
        val parsed = URI(uri)
        if (parsed.scheme == "file") File(parsed) else null
    }.getOrNull()

    internal fun isBackupFilename(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".jsonl") || lower.endsWith(".ncryptsec")
    }
}
