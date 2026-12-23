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

internal interface ToastComObject {
    val pointer: Pointer

    fun call(slot: Int, vararg args: Any?): Int

    fun query(iid: String): ToastComObject

    fun release()
}

private class RealToastComObject(private val com: WinRt.Com) : ToastComObject {
    override val pointer: Pointer get() = com.pointer

    override fun call(slot: Int, vararg args: Any?): Int = com.call(slot, *args)

    override fun query(iid: String): ToastComObject = RealToastComObject(com.query(iid))

    override fun release() {
        com.Release()
    }
}

internal interface WindowsToastBridge {
    fun ensureRoInitialized()

    fun registryCreateKey(key: String)

    fun registrySetStringValue(key: String, name: String, value: String)

    fun dataDir(): File

    fun activationFactory(className: String, iid: String): ToastComObject

    fun activateInstance(className: String): ToastComObject

    fun <T> withHString(text: String, block: (Pointer?) -> T): T

    fun wrapCom(pointer: Pointer): ToastComObject

    fun readAndDeleteHString(hstring: Pointer?): String
}

private object RealWindowsToastBridge : WindowsToastBridge {
    override fun ensureRoInitialized() = WinRt.ensureRoInitialized()

    override fun registryCreateKey(key: String) {
        Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, key)
    }

    override fun registrySetStringValue(key: String, name: String, value: String) {
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, name, value)
    }

    override fun dataDir(): File = AppDirs.dataDir

    override fun activationFactory(className: String, iid: String): ToastComObject = RealToastComObject(WinRt.activationFactory(className, iid))

    override fun activateInstance(className: String): ToastComObject = RealToastComObject(WinRt.activateInstance(className))

    override fun <T> withHString(text: String, block: (Pointer?) -> T): T = WinRt.withHString(text, block)

    override fun wrapCom(pointer: Pointer): ToastComObject = RealToastComObject(WinRt.Com(pointer))

    override fun readAndDeleteHString(hstring: Pointer?): String = WinRt.readAndDeleteHString(hstring)
}

@Suppress("NoComments")
internal object WindowsToasts {
    private const val IID_MANAGER_STATICS = "{50AC103F-D235-4598-BBEF-98FE4D1A3AD4}"
    private const val IID_TOAST_FACTORY = "{04124B20-82C6-4229-B109-FD9ED4662B53}"
    private const val IID_XML_DOCUMENT = "{F7F3A506-1E87-42D6-BCFB-B8C809FA5494}"
    private const val IID_XML_DOCUMENT_IO = "{6CD0E74E-EE65-4489-9EBF-CA43E87BA637}"
    private const val IID_ACTIVATED_ARGS = "{E3BF92F3-C197-436F-8265-0625824F8DAC}"

    private const val IID_ACTIVATED_HANDLER = "{AB54DE2D-97D9-5528-B6AD-105AFE156530}"

    private const val CLOSE_TIMEOUT_SECONDS = 2L
    private const val MAX_LIVE_HANDLERS = 32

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

    internal var bridge: WindowsToastBridge = RealWindowsToastBridge
    internal var maxLiveHandlers: Int = MAX_LIVE_HANDLERS

    private var notifier: ToastComObject? = null
    private var toastFactory: ToastComObject? = null

    val appUserModelId: String = "com.greenart7c3.nostrsigner${BuildVariant.suffix}"

    internal fun resetForTest() {
        worker.submit {
            live.keys.toList().forEach { releaseWithoutHiding(it) }
            notifier = null
            toastFactory = null
            bridge = RealWindowsToastBridge
            maxLiveHandlers = MAX_LIVE_HANDLERS
        }.get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun register() {
        val key = "Software\\Classes\\AppUserModelId\\$appUserModelId"
        bridge.registryCreateKey(key)
        bridge.registrySetStringValue(key, "DisplayName", BuildVariant.appName)
        iconFile()?.let { bridge.registrySetStringValue(key, "IconUri", it.absolutePath) }
    }

    private fun iconFile(): File? = try {
        val file = File(bridge.dataDir(), "notification-icon.png")
        if (!file.isFile) {
            WindowsToasts::class.java.getResourceAsStream("/icon.png")?.use { icon -> file.outputStream().use { icon.copyTo(it) } }
        }
        file.takeIf { it.isFile }
    } catch (e: Exception) {
        AmberLogger.d("WindowsToasts", "notification icon unavailable: ${e.message}")
        null
    }

    private fun notifier(): ToastComObject = notifier ?: run {
        bridge.ensureRoInitialized()
        register()
        val manager = bridge.activationFactory("Windows.UI.Notifications.ToastNotificationManager", IID_MANAGER_STATICS)
        val created = bridge.withHString(appUserModelId) { id ->
            val out = PointerByReference()
            WinRt.checkHresult(manager.call(MANAGER_CREATE_NOTIFIER_WITH_ID, id, out), "CreateToastNotifierWithId")
            bridge.wrapCom(out.value)
        }
        manager.release()
        toastFactory = bridge.activationFactory("Windows.UI.Notifications.ToastNotification", IID_TOAST_FACTORY)
        notifier = created
        created
    }

    private data class ToastResources(val toast: ToastComObject, val token: Long)

    private val live = LinkedHashMap<ActivatedHandler, ToastResources>()

    private fun close(handler: ActivatedHandler) {
        val resources = live.remove(handler) ?: return
        try {
            resources.toast.call(TOAST_REMOVE_ACTIVATED, resources.token)
            notifier?.call(NOTIFIER_HIDE, resources.toast.pointer)
        } catch (e: Throwable) {
            AmberLogger.d("WindowsToasts", "closing toast failed: ${e.message}")
        } finally {
            resources.toast.release()
            handler.dispose()
        }
    }

    private fun releaseWithoutHiding(handler: ActivatedHandler) {
        val resources = live.remove(handler) ?: return
        try {
            resources.toast.call(TOAST_REMOVE_ACTIVATED, resources.token)
        } catch (e: Throwable) {
            AmberLogger.d("WindowsToasts", "detaching toast failed: ${e.message}")
        } finally {
            resources.toast.release()
            handler.dispose()
        }
    }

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
                    bridge.wrapCom(out.value)
                } finally {
                    document.release()
                }
                val handler = ActivatedHandler { argument -> callbacks.execute { onAction(argument) } }
                val token = LongByReference()
                try {
                    WinRt.checkHresult(toast.call(TOAST_ADD_ACTIVATED, handler.pointer, token), "add_Activated")
                    WinRt.checkHresult(notifier.call(NOTIFIER_SHOW, toast.pointer), "Show")
                } catch (e: Throwable) {
                    toast.release()
                    handler.dispose()
                    throw e
                }
                while (live.size >= maxLiveHandlers) {
                    releaseWithoutHiding(live.entries.iterator().next().key)
                }
                live[handler] = ToastResources(toast, token.value)
                val closer: () -> Unit = {
                    try {
                        worker.submit { close(handler) }.get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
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

    private fun loadXml(xml: String): ToastComObject {
        val instance = bridge.activateInstance("Windows.Data.Xml.Dom.XmlDocument")
        try {
            val io = instance.query(IID_XML_DOCUMENT_IO)
            try {
                bridge.withHString(xml) { WinRt.checkHresult(io.call(XML_IO_LOAD_XML, it), "LoadXml") }
            } finally {
                io.release()
            }
            return instance.query(IID_XML_DOCUMENT)
        } finally {
            instance.release()
        }
    }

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

    internal class ActivatedHandler(private val onActivated: (String) -> Unit) {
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
            if (AutoStart.isWindows && bridge === RealWindowsToastBridge) {
                vtable.setPointer(0L, CallbackReference.getFunctionPointer(queryInterface))
                vtable.setPointer(1L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(refCount))
                vtable.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(refCount))
                vtable.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(invoke))
                self.setPointer(0, vtable)
            }
        }

        internal fun queryInterfaceForTest(iid: Pointer?, out: Pointer?): Int = queryInterface.invoke(self, iid, out)

        internal fun refCountForTest(): Int = refCount.invoke(self)

        internal fun invokeForTest(args: Pointer?): Int = invoke.invoke(self, null, args)

        private fun argumentOf(args: Pointer): String {
            val activated = bridge.wrapCom(args).query(IID_ACTIVATED_ARGS)
            try {
                val out = PointerByReference()
                WinRt.checkHresult(activated.call(ARGS_GET_ARGUMENTS, out), "get_Arguments")
                return bridge.readAndDeleteHString(out.value)
            } finally {
                activated.release()
            }
        }

        fun dispose() {
            self.close()
            vtable.close()
        }
    }
}
