package com.greenart7c3.nostrsigner.desktop.core

import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Windows toast notifications with buttons, straight through the WinRT
 * `Windows.UI.Notifications` API (JNA, no helper process): the AWT tray
 * notification can neither carry Approve / Reject nor be taken down again.
 *
 * Amber is not a packaged (MSIX) app, so it posts under an AppUserModelID it
 * registers for the current user ([register]), which is what names the toast
 * "Amber" and gives it the icon. Button and body clicks come back through the
 * toast's `Activated` event, which Windows raises in this process for as long
 * as Amber runs: there is no COM activator and no URL scheme, so nothing
 * outside the process can answer a request through a toast.
 *
 * Every WinRT call runs on one thread ([worker], a multithreaded apartment);
 * the event arrives on a Windows thread pool thread and is handed to
 * [callbacks] so the handler never blocks Windows.
 */
@Suppress("NoComments")
internal object WindowsToasts {
    private const val IID_MANAGER_STATICS = "{50AC103F-D235-4598-BBEF-98FE4D1A3AD4}"
    private const val IID_TOAST_FACTORY = "{04124B20-82C6-4229-B109-FD9ED4662B53}"
    private const val IID_XML_DOCUMENT = "{F7F3A506-1E87-42D6-BCFB-B8C809FA5494}"
    private const val IID_XML_DOCUMENT_IO = "{6CD0E74E-EE65-4489-9EBF-CA43E87BA637}"
    private const val IID_ACTIVATED_ARGS = "{E3BF92F3-C197-436F-8265-0625824F8DAC}"

    /** `ITypedEventHandler<ToastNotification, IInspectable>`. */
    private const val IID_ACTIVATED_HANDLER = "{AB54DE2D-97D9-5528-B6AD-105AFE156530}"

    private const val CLOSE_TIMEOUT_SECONDS = 2L

    /** `NotificationSetting.Enabled`. */
    private const val SETTING_ENABLED = 0

    const val DEFAULT_ACTION = "default"

    // IInspectable takes the first six vtable slots; these follow them.
    private const val MANAGER_CREATE_NOTIFIER_WITH_ID = 7
    private const val NOTIFIER_SHOW = 6
    private const val NOTIFIER_HIDE = 7
    private const val NOTIFIER_GET_SETTING = 8
    private const val FACTORY_CREATE_TOAST = 6
    private const val XML_IO_LOAD_XML = 6
    private const val TOAST_ADD_ACTIVATED = 11
    private const val TOAST_REMOVE_ACTIVATED = 12
    private const val ARGS_GET_ARGUMENTS = 6

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amber-toast").apply { isDaemon = true }
    }
    private val callbacks = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amber-toast-action").apply { isDaemon = true }
    }

    /** Only touched on [worker]. */
    private var notifier: WinRt.Com? = null
    private var toastFactory: WinRt.Com? = null

    val appUserModelId: String = "com.greenart7c3.nostrsigner${BuildVariant.suffix}"

    /**
     * Name the toasts: an unpackaged app has no identity of its own, and a
     * toast posted under an unknown id is dropped. Per user, no admin rights.
     */
    private fun register() {
        val key = "Software\\Classes\\AppUserModelId\\$appUserModelId"
        Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, key)
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, "DisplayName", BuildVariant.appName)
        iconFile()?.let { Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, "IconUri", it.absolutePath) }
    }

    /** The app icon as a file Windows can read (the resource lives in the jar). */
    private fun iconFile(): File? = try {
        val file = File(AppDirs.dataDir, "notification-icon.png")
        if (!file.isFile) {
            WindowsToasts::class.java.getResourceAsStream("/icon.png")?.use { icon -> file.outputStream().use { icon.copyTo(it) } }
        }
        file.takeIf { it.isFile }
    } catch (e: Exception) {
        AmberLogger.d("WindowsToasts", "notification icon unavailable: ${e.message}")
        null
    }

    private fun notifier(): WinRt.Com = notifier ?: run {
        WinRt.ensureRoInitialized()
        register()
        val manager = WinRt.activationFactory("Windows.UI.Notifications.ToastNotificationManager", IID_MANAGER_STATICS)
        val created = WinRt.withHString(appUserModelId) { id ->
            val out = PointerByReference()
            WinRt.checkHresult(manager.call(MANAGER_CREATE_NOTIFIER_WITH_ID, id, out), "CreateToastNotifierWithId")
            WinRt.Com(out.value)
        }
        manager.Release()
        toastFactory = WinRt.activationFactory("Windows.UI.Notifications.ToastNotification", IID_TOAST_FACTORY)
        notifier = created
        created
    }

    /**
     * Handlers Windows may still call, so neither they nor their callbacks are
     * collected while a toast is up. Only touched on [worker].
     */
    private val live = mutableSetOf<ActivatedHandler>()

    private fun close(toast: WinRt.Com, handler: ActivatedHandler, token: Long) {
        if (!live.remove(handler)) return
        try {
            toast.call(TOAST_REMOVE_ACTIVATED, token)
            notifier?.call(NOTIFIER_HIDE, toast.pointer)
        } catch (e: Throwable) {
            AmberLogger.d("WindowsToasts", "closing toast failed: ${e.message}")
        } finally {
            toast.Release()
            handler.dispose()
        }
    }

    /**
     * Post a toast with [actions] as (argument, label) buttons and run
     * [onAction] with the argument the user picks ([DEFAULT_ACTION] for a click
     * on the body). Returns what takes the toast down again, from the screen
     * and the notification center; calling it twice, or after a click, is
     * harmless. Throws when WinRT is unavailable or the user turned Amber's
     * notifications off, so the caller can show the request some other way.
     */
    fun show(title: String, message: String, actions: List<Pair<String, String>>, onAction: (String) -> Unit): () -> Unit = try {
        worker.submit(
            Callable {
                val notifier = notifier()
                val setting = IntByReference()
                // Fails with "element not found" until the id has posted its
                // first toast, so only a setting Windows does report counts.
                if (notifier.call(NOTIFIER_GET_SETTING, setting) >= 0 && setting.value != SETTING_ENABLED) {
                    throw IllegalStateException("notifications are off (setting ${setting.value})")
                }

                val document = loadXml(toastXml(title, message, actions))
                val toast = try {
                    val out = PointerByReference()
                    WinRt.checkHresult(toastFactory!!.call(FACTORY_CREATE_TOAST, document.pointer, out), "CreateToastNotification")
                    WinRt.Com(out.value)
                } finally {
                    document.Release()
                }
                val handler = ActivatedHandler { argument -> callbacks.execute { onAction(argument) } }
                val token = LongByReference()
                try {
                    WinRt.checkHresult(toast.call(TOAST_ADD_ACTIVATED, handler.pointer, token), "add_Activated")
                    WinRt.checkHresult(notifier.call(NOTIFIER_SHOW, toast.pointer), "Show")
                } catch (e: Throwable) {
                    toast.Release()
                    handler.dispose()
                    throw e
                }
                live += handler
                val registration = token.value
                // Waits for the toast to be gone, so one closed while Amber
                // quits is really taken down before the process ends.
                val closer: () -> Unit = {
                    try {
                        worker.submit { close(toast, handler, registration) }.get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    } catch (e: Exception) {
                        AmberLogger.d("WindowsToasts", "closing toast did not finish: ${e.message}")
                    }
                }
                closer
            },
        ).get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    private fun loadXml(xml: String): WinRt.Com {
        val instance = WinRt.activateInstance("Windows.Data.Xml.Dom.XmlDocument")
        try {
            val io = instance.query(IID_XML_DOCUMENT_IO)
            try {
                WinRt.withHString(xml) { WinRt.checkHresult(io.call(XML_IO_LOAD_XML, it), "LoadXml") }
            } finally {
                io.Release()
            }
            return instance.query(IID_XML_DOCUMENT)
        } finally {
            instance.Release()
        }
    }

    /**
     * The toast's XML: the title, up to two more lines of [message] (a generic
     * toast shows three text lines), and one button per action. `duration`
     * long keeps it on screen for about as long as the Linux notification.
     */
    internal fun toastXml(title: String, message: String, actions: List<Pair<String, String>>): String = buildString {
        append("<toast launch=\"").append(DEFAULT_ACTION).append("\" duration=\"long\">")
        append("<visual><binding template=\"ToastGeneric\">")
        append("<text>").append(xml(title)).append("</text>")
        message.lines().filter { it.isNotBlank() }.take(2).forEach { append("<text>").append(xml(it)).append("</text>") }
        append("</binding></visual>")
        if (actions.isNotEmpty()) {
            append("<actions>")
            actions.forEach { (argument, label) ->
                append("<action content=\"").append(xml(label)).append("\" arguments=\"").append(xml(argument)).append("\"/>")
            }
            append("</actions>")
        }
        append("</toast>")
    }

    /** Escaped for XML text and attributes; characters XML 1.0 cannot carry are dropped. */
    private fun xml(text: String): String = buildString {
        text.forEach { c ->
            when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c == '\'' -> append("&apos;")
                c < ' ' && c != '\t' -> Unit
                c == '\uFFFE' || c == '\uFFFF' -> Unit
                else -> append(c)
            }
        }
    }

    /**
     * The COM object Windows calls when the toast is clicked: a hand-built
     * vtable (QueryInterface, AddRef, Release, Invoke) over JNA callbacks.
     * Its memory must outlive the registration, so [live] keeps it until
     * the handler is removed again; reference counting is therefore a no-op.
     */
    private class ActivatedHandler(private val onActivated: (String) -> Unit) {
        private fun interface QueryInterface : StdCallLibrary.StdCallCallback {
            fun invoke(self: Pointer?, iid: Pointer?, out: Pointer?): Int
        }

        private fun interface RefCount : StdCallLibrary.StdCallCallback {
            fun invoke(self: Pointer?): Int
        }

        private fun interface Invoke : StdCallLibrary.StdCallCallback {
            fun invoke(self: Pointer?, sender: Pointer?, args: Pointer?): Int
        }

        private val accepted = setOf(WinRt.IID_UNKNOWN, WinRt.IID_AGILE_OBJECT, IID_ACTIVATED_HANDLER)
        private val self = Memory(Native.POINTER_SIZE.toLong())
        private val vtable = Memory(4L * Native.POINTER_SIZE)

        private val queryInterface = QueryInterface { _, iid, out ->
            val asked = iid?.let { Guid.GUID(it).toGuidString().uppercase() }
            if (asked in accepted) {
                out?.setPointer(0, self)
                WinRt.S_OK
            } else {
                out?.setPointer(0, Pointer.NULL)
                WinRt.E_NOINTERFACE
            }
        }
        private val refCount = RefCount { 1 }
        private val invoke = Invoke { _, _, args ->
            try {
                args?.let { argumentOf(it) }?.let(onActivated)
            } catch (e: Throwable) {
                AmberLogger.d("WindowsToasts", "toast activation failed: ${e.message}")
            }
            WinRt.S_OK
        }

        val pointer: Pointer get() = self

        init {
            vtable.setPointer(0L, CallbackReference.getFunctionPointer(queryInterface))
            vtable.setPointer(1L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(refCount))
            vtable.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(refCount))
            vtable.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(invoke))
            self.setPointer(0, vtable)
        }

        /** `ToastActivatedEventArgs.Arguments`: the clicked button's argument, or the toast's `launch`. */
        private fun argumentOf(args: Pointer): String {
            val activated = WinRt.Com(args).query(IID_ACTIVATED_ARGS)
            try {
                val out = PointerByReference()
                WinRt.checkHresult(activated.call(ARGS_GET_ARGUMENTS, out), "get_Arguments")
                return WinRt.readAndDeleteHString(out.value)
            } finally {
                activated.Release()
            }
        }

        /** Let the native memory go, once Windows no longer holds the handler. */
        fun dispose() {
            self.close()
            vtable.close()
        }
    }
}
