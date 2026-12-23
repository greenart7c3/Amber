package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.DbusNotifications
import com.greenart7c3.nostrsigner.desktop.core.MacNotificationBridge
import com.greenart7c3.nostrsigner.desktop.core.MacNotifications
import com.greenart7c3.nostrsigner.desktop.core.Notifier
import com.greenart7c3.nostrsigner.desktop.core.NotifierBackend
import com.greenart7c3.nostrsigner.desktop.core.NotifierPlatform
import com.greenart7c3.nostrsigner.desktop.core.ToastComObject
import com.greenart7c3.nostrsigner.desktop.core.WinRt
import com.greenart7c3.nostrsigner.desktop.core.WindowsToastBridge
import com.greenart7c3.nostrsigner.desktop.core.WindowsToasts
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Guid
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlatformNotificationsCoverageTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("amber-notify-test").toFile()
        Notifier.resetForTest()
        WindowsToasts.resetForTest()
        MacNotifications.resetForTest()
    }

    @After
    fun tearDown() {
        Notifier.resetForTest()
        WindowsToasts.resetForTest()
        MacNotifications.resetForTest()
        tempDir.deleteRecursively()
    }

    private class FakeToastCom(
        override val pointer: Pointer,
        private val onCall: (Int, Array<out Any?>) -> Int = { _, _ -> 0 },
        private val onQuery: ((String) -> ToastComObject)? = null,
    ) : ToastComObject {
        override fun call(slot: Int, vararg args: Any?): Int = onCall(slot, args)

        override fun query(iid: String): ToastComObject = onQuery?.invoke(iid) ?: this

        override fun release() = Unit
    }

    private class FakeWindowsBridge(
        private val dir: File,
        var settingHr: Int = 0,
        var settingValue: Int = 0,
        var showHr: Int = 0,
        var closeThrows: Boolean = false,
        var argText: String = "approve",
    ) : WindowsToastBridge {
        val registryWrites = mutableMapOf<String, String>()
        val loadedXml = mutableListOf<String>()
        val shownToasts = AtomicInteger()
        val hiddenToasts = AtomicInteger()
        val detachedToasts = AtomicInteger()
        private var nextPtr = 0x1000L
        private val comByPtr = mutableMapOf<Pointer, ToastComObject>()
        private val hstrings = mutableMapOf<Pointer, String>()

        private fun nextPointer(): Pointer = Pointer.createConstant(nextPtr++)

        override fun ensureRoInitialized() = Unit

        override fun registryCreateKey(key: String) {
            registryWrites["create:$key"] = "1"
        }

        override fun registrySetStringValue(key: String, name: String, value: String) {
            registryWrites["$key:$name"] = value
        }

        override fun dataDir(): File = dir

        private fun makeNotifierCom(): ToastComObject {
            val notifierPtr = nextPointer()
            return FakeToastCom(
                notifierPtr,
                onCall = { slot, nArgs ->
                    when (slot) {
                        8 -> {
                            (nArgs[0] as IntByReference).value = settingValue
                            settingHr
                        }
                        6 -> {
                            shownToasts.incrementAndGet()
                            showHr
                        }
                        7 -> {
                            if (closeThrows) throw IllegalStateException("hide boom")
                            hiddenToasts.incrementAndGet()
                            0
                        }
                        else -> 0
                    }
                },
            ).also { comByPtr[notifierPtr] = it }
        }

        private fun makeToastCom(): ToastComObject {
            val toastPtr = nextPointer()
            return FakeToastCom(
                toastPtr,
                onCall = { slot, tArgs ->
                    when (slot) {
                        11 -> {
                            (tArgs[1] as LongByReference).value = 77L
                            0
                        }
                        12 -> {
                            if (closeThrows) throw IllegalStateException("detach boom")
                            detachedToasts.incrementAndGet()
                            0
                        }
                        else -> 0
                    }
                },
            ).also { comByPtr[toastPtr] = it }
        }

        override fun activationFactory(className: String, iid: String): ToastComObject {
            val ptr = nextPointer()
            return FakeToastCom(
                ptr,
                onCall = { _, args ->
                    val out = args[1] as PointerByReference
                    val created = if (className.endsWith("ToastNotificationManager")) makeNotifierCom() else makeToastCom()
                    out.value = created.pointer
                    0
                },
            )
        }

        override fun activateInstance(className: String): ToastComObject {
            val ioObj = FakeToastCom(
                nextPointer(),
                onCall = { _, args ->
                    loadedXml += hstrings[args[0] as Pointer].orEmpty()
                    0
                },
            )
            val docObj = FakeToastCom(nextPointer())
            return FakeToastCom(
                nextPointer(),
                onQuery = { iid -> if (iid == "{6CD0E74E-EE65-4489-9EBF-CA43E87BA637}") ioObj else docObj },
            )
        }

        override fun <T> withHString(text: String, block: (Pointer?) -> T): T {
            val ptr = nextPointer()
            hstrings[ptr] = text
            return try {
                block(ptr)
            } finally {
                hstrings.remove(ptr)
            }
        }

        override fun wrapCom(pointer: Pointer): ToastComObject = comByPtr[pointer] ?: FakeToastCom(
            pointer,
            onCall = { slot, args ->
                if (slot == 6) {
                    val hstr = nextPointer()
                    hstrings[hstr] = argText
                    (args[0] as PointerByReference).value = hstr
                }
                0
            },
        )

        override fun readAndDeleteHString(hstring: Pointer?): String = hstring?.let { hstrings.remove(it) }.orEmpty()
    }

    private class MacBridgeHarness(
        var hasBundleId: Boolean = true,
        var allocDelegateFails: Boolean = false,
        var osVer: String = "14.2.1",
        var closeThrows: Boolean = false,
    ) {
        val blockInvocations = mutableListOf<List<Any?>>()
        var lastResponseAction = "approve"
        var lastResponseId = "notif-1"
        private var nextPtr = 0x5000L
        private val selectors = mutableMapOf<Pointer, String>()
        private val strings = mutableMapOf<Pointer, String>()
        private val isaPtr = Pointer.createConstant(0x9000L)

        private fun ptr(): Pointer = Pointer.createConstant(nextPtr++)

        private fun handlePointerSend(receiver: Pointer?, selector: Pointer, args: Array<out Any?>): Pointer? = when (selectors[selector].orEmpty()) {
            "bundleIdentifier" -> if (hasBundleId) ptr() else null
            "currentNotificationCenter" -> ptr()
            "stringWithUTF8String:" -> {
                val raw = args[0] as ByteArray
                ptr().also { strings[it] = String(raw, 0, raw.size - 1, Charsets.UTF_8) }
            }
            "actionIdentifier" -> ptr().also { strings[it] = lastResponseAction }
            "identifier" -> ptr().also { strings[it] = lastResponseId }
            "UTF8String" -> receiver
            else -> ptr()
        }

        fun toBridge(): MacNotificationBridge = MacNotificationBridge(
            objcGetClass = { ptr() },
            selRegisterName = { name -> ptr().also { selectors[it] = name } },
            objcAllocateClassPair = { _, _, _ -> if (allocDelegateFails) null else ptr() },
            objcRegisterClassPair = {},
            classAddMethod = { _, _, _, _ -> true },
            autoreleasePoolPush = { ptr() },
            autoreleasePoolPop = {},
            msgSendPointer = ::handlePointerSend,
            msgSendVoid = { _, selector, _ ->
                if (closeThrows && selectors[selector].orEmpty().startsWith("remove")) {
                    throw IllegalStateException("mac close boom")
                }
            },
            loadUserNotificationsFramework = {},
            globalBlockIsa = { isaPtr },
            invokeBlock = { _, args -> blockInvocations += args.toList() },
            readUtf8 = { pointer -> strings[pointer].orEmpty() },
            osVersion = { osVer },
        )
    }

    private class FakeProcess(
        private val stdout: String,
        private val finishImmediately: Boolean,
        private val exitCode: Int = 0,
    ) : Process() {
        val destroyed = AtomicBoolean(false)

        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(stdout.toByteArray(Charsets.UTF_8))

        override fun getErrorStream(): InputStream = InputStream.nullInputStream()

        override fun waitFor(): Int = exitCode

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = finishImmediately

        override fun exitValue(): Int = exitCode

        override fun destroy() {
            destroyed.set(true)
        }
    }

    @Test
    fun windowsToastsShowCloseEvictAndHandleErrors() {
        val bridge = FakeWindowsBridge(tempDir)
        WindowsToasts.bridge = bridge
        WindowsToasts.maxLiveHandlers = 2

        val close1 = WindowsToasts.show("Title", "Line 1\t\uFFFE\uFFFF\u0002\nLine 2", listOf("ok" to "OK")) {}
        val close2 = WindowsToasts.show("Title 2", "Body", emptyList()) {}
        val close3 = WindowsToasts.show("Title 3", "Body", emptyList()) {}

        assertEquals(3, bridge.shownToasts.get())
        assertEquals(1, bridge.detachedToasts.get())
        assertTrue(bridge.registryWrites.keys.any { it.endsWith(":DisplayName") })

        close2()
        close3()
        close1()
        assertEquals(2, bridge.hiddenToasts.get())

        bridge.settingValue = 1
        assertThrows(IllegalStateException::class.java) { WindowsToasts.show("Off", "Body", emptyList()) {} }

        bridge.settingValue = 0
        bridge.showHr = -1
        assertThrows(IllegalStateException::class.java) { WindowsToasts.show("Fail", "Body", emptyList()) {} }

        bridge.showHr = 0
        bridge.closeThrows = true
        WindowsToasts.show("CloseErr", "Body", emptyList()) {}.invoke()
    }

    @Test
    fun windowsToastsActivatedHandlerHandlesQueryInterfaceAndInvoke() {
        WindowsToasts.bridge = FakeWindowsBridge(tempDir, argText = "approve")
        val received = AtomicReference<String>()
        val handler = WindowsToasts.ActivatedHandler { received.set(it) }
        try {
            assertEquals(1, handler.refCountForTest())
            val out = Memory(Native.POINTER_SIZE.toLong())
            val acceptedGuid = Guid.IID(WinRt.IID_UNKNOWN).apply { write() }
            assertEquals(WinRt.S_OK, handler.queryInterfaceForTest(acceptedGuid.pointer, out))

            val rejectedGuid = Guid.IID("{11111111-2222-3333-4444-555555555555}").apply { write() }
            assertEquals(WinRt.E_NOINTERFACE, handler.queryInterfaceForTest(rejectedGuid.pointer, out))

            assertEquals(WinRt.S_OK, handler.invokeForTest(Pointer.createConstant(0x7777L)))
            assertEquals("approve", received.get())
            assertEquals(WinRt.S_OK, handler.invokeForTest(null))
            out.close()
        } finally {
            handler.dispose()
        }
    }

    @Test
    fun macNotificationsCoversLifecycleCategoriesClicksAndFailureBranches() {
        val harness = MacBridgeHarness()
        MacNotifications.bridge = harness.toBridge()
        MacNotifications.maxHandlers = 2

        assertTrue(MacNotifications.usable())
        assertFalse(MacNotifications.authorized(waitMs = 10))
        MacNotifications.triggerAuthorizationForTest(1)

        val clicked = CountDownLatch(2)
        val actionsSeen = mutableListOf<String>()
        val close1 = MacNotifications.show("T1", "M1\u0000", listOf("approve" to "Approve"), identifier = "id-1") {
            actionsSeen += it
            clicked.countDown()
        }
        val close2 = MacNotifications.show("T2", "M2", listOf("approve" to "Approve"), identifier = "") {}
        val close3 = MacNotifications.show("T3", "M3", emptyList(), identifier = "id-3") {
            actionsSeen += it
            clicked.countDown()
        }

        harness.lastResponseId = "id-3"
        harness.lastResponseAction = "com.apple.UNNotificationDefaultActionIdentifier"
        MacNotifications.triggerDidReceiveForTest(Pointer.createConstant(0x1L), Pointer.createConstant(0x2L))

        val close4 = MacNotifications.show("T4", "M4", listOf("reject" to "Reject"), identifier = "id-4") {
            actionsSeen += it
            clicked.countDown()
        }
        harness.lastResponseId = "id-4"
        harness.lastResponseAction = "reject"
        MacNotifications.triggerDidReceiveForTest(Pointer.createConstant(0x1L), Pointer.createConstant(0x2L))

        assertTrue(clicked.await(2, TimeUnit.SECONDS))
        assertEquals(listOf(MacNotifications.DEFAULT_ACTION, "reject"), actionsSeen)

        MacNotifications.triggerWillPresentForTest(Pointer.createConstant(0x3L))
        harness.osVer = "10.15"
        MacNotifications.triggerWillPresentForTest(Pointer.createConstant(0x4L))
        assertTrue(harness.blockInvocations.any { it == listOf(24L) })
        assertTrue(harness.blockInvocations.any { it == listOf(4L) })

        close1()
        close2()
        close3()
        harness.closeThrows = true
        close4()

        MacNotifications.resetForTest()
        MacNotifications.bridge = MacBridgeHarness(hasBundleId = false).toBridge()
        assertFalse(MacNotifications.usable())
        assertFalse(MacNotifications.authorized(waitMs = 10))

        MacNotifications.resetForTest()
        MacNotifications.bridge = MacBridgeHarness(allocDelegateFails = true).toBridge()
        assertFalse(MacNotifications.usable())
    }

    @Test
    fun notifierRoutesWindowsAndHandlesFailures() {
        val actionFired = AtomicReference<String>()
        val activateCount = AtomicInteger()
        val closed = AtomicInteger()
        var capturedCallback: ((String) -> Unit)? = null

        Notifier.backend = NotifierBackend(
            platform = NotifierPlatform.WINDOWS,
            windowsShow = { _, _, _, onAction ->
                capturedCallback = onAction
                { closed.incrementAndGet() }
            },
        )
        assertTrue(Notifier.nativeButtons())
        assertNull(Notifier.notify("Plain", "No actions"))
        val prev = Notifier.Notification(tracked = false) { closed.incrementAndGet() }
        val winNote = Notifier.notify(
            title = "Sign",
            message = "Note",
            actions = listOf(Notifier.Action("ok", "OK") { actionFired.set("ok") }),
            replaces = prev,
            onActivate = { activateCount.incrementAndGet() },
        )
        assertNotNull(winNote)
        capturedCallback?.invoke(WindowsToasts.DEFAULT_ACTION)
        capturedCallback?.invoke("ok")
        assertEquals(1, activateCount.get())
        assertEquals("ok", actionFired.get())
        winNote?.closeOnCallingThread()
        assertEquals(2, closed.get())

        Notifier.backend = NotifierBackend(
            platform = NotifierPlatform.WINDOWS,
            windowsShow = { _, _, _, _ -> throw IllegalStateException("win fail") },
        )
        assertNull(Notifier.notify("Fail", "Body", onActivate = {}))
    }

    @Test
    fun notifierRoutesMacAndOtherPlatforms() {
        val actionFired = AtomicReference<String>()
        val activateCount = AtomicInteger()
        var capturedCallback: ((String) -> Unit)? = null

        Notifier.backend = NotifierBackend(
            platform = NotifierPlatform.MAC,
            macUsable = { true },
            macAuthorized = { true },
            macShow = { _, _, _, _, onAction ->
                capturedCallback = onAction
                {}
            },
        )
        assertTrue(Notifier.nativeButtons())
        assertNull(Notifier.notify("Plain", "No actions"))
        val macNote = Notifier.notify(
            title = "Mac",
            message = "Body",
            actions = listOf(Notifier.Action("deny", "Deny") { actionFired.set("deny") }),
            replaceKey = "key-1",
            onActivate = { activateCount.incrementAndGet() },
        )
        assertNotNull(macNote)
        capturedCallback?.invoke(MacNotifications.DEFAULT_ACTION)
        capturedCallback?.invoke("deny")
        assertEquals(1, activateCount.get())
        assertEquals("deny", actionFired.get())

        Notifier.backend = NotifierBackend(
            platform = NotifierPlatform.MAC,
            macUsable = { true },
            macAuthorized = { false },
            macShow = { _, _, _, _, _ -> throw IllegalStateException("mac fail") },
        )
        assertFalse(Notifier.nativeButtons())
        assertNull(Notifier.notify("Fail", "Body", onActivate = {}))

        Notifier.backend = NotifierBackend(platform = NotifierPlatform.OTHER)
        assertFalse(Notifier.nativeButtons())
        assertNull(Notifier.notify("Other", "Body", onActivate = {}))
    }

    @Test
    fun notifierLinuxCoversDbusOmarchyDismissAndDaemonDetection() {
        val commands = mutableListOf<List<String>>()
        val dbusCallbacks = mutableListOf<(String) -> Unit>()
        val quickshellDir = File(tempDir, "quickshell/omarchy").apply {
            File(this, "plugins/notifications").mkdirs()
            File(this, "plugins/notifications/DeedButton.qml").writeText("Item {}")
        }

        Notifier.backend = NotifierBackend(
            platform = NotifierPlatform.LINUX,
            runCommand = { cmd ->
                commands += cmd
                true
            },
            gdbus = { _, _, method, _ ->
                when (method) {
                    "org.freedesktop.Notifications.GetServerInformation" -> "('quickshell', 'org.quickshell', '1.0', '1.2')"
                    "org.freedesktop.DBus.GetConnectionUnixProcessID" -> "(uint32 4242,)"
                    else -> null
                }
            },
            readProcCmdline = { "quickshell\u0000-p\u0000${quickshellDir.absolutePath}\u0000" },
            dbusShow = { _, _, _, _, _, _, cb ->
                dbusCallbacks += cb
                99L
            },
            dbusClose = { false },
        )

        assertTrue(Notifier.nativeButtons())
        val invoked = AtomicReference<String>()
        val n1 = Notifier.notify(
            title = "Amber Request",
            message = "Sign event",
            actions = listOf(Notifier.Action("approve", "Approve") { invoked.set("approve") }),
            onActivate = { invoked.set("default") },
        )
        assertNotNull(n1)
        dbusCallbacks.last().invoke("approve")
        assertEquals("approve", invoked.get())
        dbusCallbacks.last().invoke("default")
        assertEquals("default", invoked.get())
        n1?.closeOnCallingThread()
        assertTrue(commands.any { cmd -> cmd.any { it.contains("CloseNotification") } })
        assertTrue(commands.any { it.firstOrNull() == "omarchy-shell" })

        Notifier.backend = NotifierBackend(platform = NotifierPlatform.LINUX, gdbus = { _, _, _, _ -> "('mako', 'e', '1', '1')" })
        assertFalse(Notifier.nativeButtons())
        Notifier.backend = NotifierBackend(platform = NotifierPlatform.LINUX, gdbus = { _, _, _, _ -> "('gnome-shell', 'G', '46', '1')" })
        assertTrue(Notifier.nativeButtons())
        Notifier.backend = NotifierBackend(platform = NotifierPlatform.LINUX, gdbus = { _, _, _, _ -> throw IllegalStateException("fail") })
        assertFalse(Notifier.nativeButtons())
    }

    @Test
    fun notifierLinuxFallsBackToNotifySendAndPlainGdbus() {
        val notifySendClicked = CountDownLatch(1)
        Notifier.backend = NotifierBackend(
            platform = NotifierPlatform.LINUX,
            runCommand = { cmd -> cmd.firstOrNull() == "gdbus" },
            dbusShow = { _, _, _, _, _, _, _ -> throw IllegalStateException("dbus unavailable") },
            startNotifySend = { FakeProcess("123\napprove\n", finishImmediately = false) },
        )
        val n2 = Notifier.notify(
            title = "Fallback",
            message = "Via notify-send",
            actions = listOf(Notifier.Action("approve", "Approve") { notifySendClicked.countDown() }),
            onActivate = {},
        )
        assertNotNull(n2)
        assertTrue(notifySendClicked.await(2, TimeUnit.SECONDS))
        n2?.closeOnCallingThread()

        Notifier.backend = NotifierBackend(
            platform = NotifierPlatform.LINUX,
            runCommand = { cmd -> cmd.firstOrNull() == "gdbus" },
            dbusShow = { _, _, _, _, _, _, _ -> throw IllegalStateException("no dbus") },
            startNotifySend = { FakeProcess("", finishImmediately = true, exitCode = 1) },
        )
        assertNotNull(Notifier.notify("Plain", "Body"))
    }

    @Test
    fun dbusNotificationsChecksDaemonSourceAndCloseWhenDisconnected() {
        val previousOwner = DbusNotifications.daemonOwner
        try {
            DbusNotifications.daemonOwner = null
            assertFalse(DbusNotifications.isFromDaemon(":1.42"))
            DbusNotifications.daemonOwner = ":1.42"
            assertTrue(DbusNotifications.isFromDaemon(":1.42"))
            assertFalse(DbusNotifications.isFromDaemon(":1.99"))
            assertFalse(DbusNotifications.close(999999L))
        } finally {
            DbusNotifications.daemonOwner = previousOwner
        }
    }
}
