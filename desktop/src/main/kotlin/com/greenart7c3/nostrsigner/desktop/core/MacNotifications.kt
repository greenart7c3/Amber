package com.greenart7c3.nostrsigner.desktop.core

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Suppress("FunctionName")
private interface MacObjC : Library {
    fun objc_getClass(name: String): Pointer?
    fun sel_registerName(name: String): Pointer
    fun objc_allocateClassPair(superclass: Pointer?, name: String, extraBytes: Long): Pointer?
    fun objc_registerClassPair(cls: Pointer)
    fun class_addMethod(cls: Pointer, selector: Pointer, implementation: Callback, types: String): Boolean
    fun objc_autoreleasePoolPush(): Pointer?
    fun objc_autoreleasePoolPop(pool: Pointer?)
}

private val defaultMacObjc: MacObjC by lazy { Native.load("objc", MacObjC::class.java) }
private val defaultMacMsgSend: Function by lazy { Function.getFunction("objc", "objc_msgSend") }

private const val MAC_BLOCK_INVOKE_OFFSET = 16L

internal class MacNotificationBridge(
    val objcGetClass: (String) -> Pointer? = { name -> defaultMacObjc.objc_getClass(name) },
    val selRegisterName: (String) -> Pointer = { name -> defaultMacObjc.sel_registerName(name) },
    val objcAllocateClassPair: (Pointer?, String, Long) -> Pointer? = { sup, name, extra ->
        defaultMacObjc.objc_allocateClassPair(sup, name, extra)
    },
    val objcRegisterClassPair: (Pointer) -> Unit = { cls -> defaultMacObjc.objc_registerClassPair(cls) },
    val classAddMethod: (Pointer, Pointer, Callback, String) -> Boolean = { cls, sel, impl, types ->
        defaultMacObjc.class_addMethod(cls, sel, impl, types)
    },
    val autoreleasePoolPush: () -> Pointer? = { defaultMacObjc.objc_autoreleasePoolPush() },
    val autoreleasePoolPop: (Pointer?) -> Unit = { pool -> defaultMacObjc.objc_autoreleasePoolPop(pool) },
    val msgSendPointer: (Pointer?, Pointer, Array<out Any?>) -> Pointer? = { recv, sel, args ->
        defaultMacMsgSend.invokePointer(arrayOf(recv, sel, *args))
    },
    val msgSendVoid: (Pointer?, Pointer, Array<out Any?>) -> Unit = { recv, sel, args ->
        defaultMacMsgSend.invoke(Void.TYPE, arrayOf(recv, sel, *args))
    },
    val loadUserNotificationsFramework: () -> Unit = {
        NativeLibrary.getInstance("/System/Library/Frameworks/UserNotifications.framework/UserNotifications")
    },
    val globalBlockIsa: () -> Pointer = {
        NativeLibrary.getInstance("System").getGlobalVariableAddress("_NSConcreteGlobalBlock")
    },
    val invokeBlock: (Pointer, Array<out Any?>) -> Unit = { block, args ->
        Function.getFunction(block.getPointer(MAC_BLOCK_INVOKE_OFFSET)).invoke(Void.TYPE, arrayOf(block, *args))
    },
    val readUtf8: (Pointer) -> String = { pointer -> pointer.getString(0, "UTF-8") },
    val osVersion: () -> String = { System.getProperty("os.version").orEmpty() },
)

@Suppress("NoComments")
internal object MacNotifications {
    const val DEFAULT_ACTION = "default"

    private const val APPLE_DEFAULT_ACTION = "com.apple.UNNotificationDefaultActionIdentifier"

    private const val AUTHORIZATION_ALERT = 4L

    private const val PRESENT_LIST_AND_BANNER = 24L
    private const val PRESENT_ALERT = 4L

    private const val CLOSE_TIMEOUT_SECONDS = 2L
    private const val MAX_HANDLERS = 64

    private const val BLOCK_IS_GLOBAL = 1 shl 28

    private const val BLOCK_INVOKE_OFFSET = MAC_BLOCK_INVOKE_OFFSET

    private fun interface AuthorizationBlock : Callback {
        fun invoke(block: Pointer?, granted: Byte, error: Pointer?)
    }

    private fun interface DelegateMethod : Callback {
        fun invoke(self: Pointer?, selector: Pointer?, center: Pointer?, subject: Pointer?, completion: Pointer?)
    }

    internal var bridge: MacNotificationBridge = MacNotificationBridge()
    internal var maxHandlers: Int = MAX_HANDLERS

    internal fun resetForTest() {
        synchronized(handlers) { handlers.clear() }
        worker.submit {
            categories.clear()
            center = null
            setUp = false
            granted = false
            authorizationAnswered = CountDownLatch(0)
            authorizationBlock = null
            pinned.clear()
            bridge = MacNotificationBridge()
            maxHandlers = MAX_HANDLERS
        }.get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    internal fun triggerAuthorizationForTest(isGranted: Byte) {
        authorizationBlockInvoke.invoke(null, isGranted, null)
    }

    internal fun triggerDidReceiveForTest(response: Pointer?, completion: Pointer?) {
        didReceive.invoke(null, null, null, response, completion)
    }

    internal fun triggerWillPresentForTest(completion: Pointer?) {
        willPresent.invoke(null, null, null, null, completion)
    }

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amber-mac-notify").apply { isDaemon = true }
    }
    private val callbacks = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amber-mac-notify-action").apply { isDaemon = true }
    }

    private val handlers = LinkedHashMap<String, (String) -> Unit>()

    private fun rememberHandler(id: String, onAction: (String) -> Unit) {
        synchronized(handlers) {
            handlers.remove(id)
            handlers[id] = onAction
            while (handlers.size > maxHandlers) {
                val eldest = handlers.entries.iterator().next().key
                handlers.remove(eldest)
            }
        }
    }

    private fun removeHandler(id: String): ((String) -> Unit)? = synchronized(handlers) { handlers.remove(id) }

    private val categories = LinkedHashMap<String, List<Pair<String, String>>>()

    private var center: Pointer? = null
    private var setUp = false

    @Volatile
    private var granted = false

    @Volatile
    private var authorizationAnswered = CountDownLatch(0)

    // Callbacks and native memory macOS keeps pointers to: never collected.
    private val authorizationBlockInvoke = AuthorizationBlock { _, isGranted, _ ->
        granted = isGranted.toInt() != 0
        authorizationAnswered.countDown()
    }
    private val didReceive = DelegateMethod { _, _, _, response, completion ->
        try {
            response?.let { clicked(it) }
        } catch (e: Throwable) {
            AmberLogger.d("MacNotifications", "notification click failed: ${e.message}")
        }
        completion?.let { invokeBlock(it) }
    }
    private val willPresent = DelegateMethod { _, _, _, _, completion ->
        completion?.let { invokeBlock(it, if (macOsMajor() >= 11) PRESENT_LIST_AND_BANNER else PRESENT_ALERT) }
    }
    private var authorizationBlock: Memory? = null

    private val pinned = mutableListOf<Memory>()

    private fun macOsMajor(): Int = bridge.osVersion().substringBefore('.').toIntOrNull() ?: 0

    private fun cls(name: String): Pointer = bridge.objcGetClass(name) ?: throw IllegalStateException("no Objective-C class $name")

    private fun send(receiver: Pointer?, selector: String, vararg args: Any?): Pointer? = bridge.msgSendPointer(receiver, bridge.selRegisterName(selector), args)

    private fun sendVoid(receiver: Pointer?, selector: String, vararg args: Any?) {
        bridge.msgSendVoid(receiver, bridge.selRegisterName(selector), args)
    }

    private fun nsString(text: String): Pointer? = send(cls("NSString"), "stringWithUTF8String:", text.replace("\u0000", "").toByteArray(Charsets.UTF_8) + 0)

    private fun string(nsString: Pointer?): String = nsString?.let { send(it, "UTF8String") }?.let { bridge.readUtf8(it) }.orEmpty()

    private fun nsArray(items: List<Pointer?>): Pointer? {
        if (items.isEmpty()) return send(cls("NSArray"), "array")
        val buffer = Memory(items.size.toLong() * Native.POINTER_SIZE)
        items.forEachIndexed { i, item -> buffer.setPointer(i.toLong() * Native.POINTER_SIZE, item) }
        return send(cls("NSArray"), "arrayWithObjects:count:", buffer, items.size.toLong())
    }

    private fun invokeBlock(block: Pointer, vararg args: Any?) {
        bridge.invokeBlock(block, args)
    }

    private fun <T> onWorker(block: () -> T): T = try {
        worker.submit(
            Callable {
                val pool = bridge.autoreleasePoolPush()
                try {
                    block()
                } finally {
                    bridge.autoreleasePoolPop(pool)
                }
            },
        ).get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    private fun center(): Pointer? {
        if (setUp) return center
        setUp = true
        val bundleId = send(send(cls("NSBundle"), "mainBundle"), "bundleIdentifier")
        if (bundleId == null) {
            AmberLogger.d("MacNotifications", "not running from an app bundle: no native notifications")
            return null
        }
        bridge.loadUserNotificationsFramework()
        val shared = send(cls("UNUserNotificationCenter"), "currentNotificationCenter") ?: return null

        val delegateClass = bridge.objcAllocateClassPair(cls("NSObject"), "AmberNotificationDelegate", 0)
            ?: throw IllegalStateException("could not create the notification delegate class")
        // v@:@@@? — void, self, _cmd, two objects and a block.
        bridge.classAddMethod(delegateClass, bridge.selRegisterName("userNotificationCenter:didReceiveNotificationResponse:withCompletionHandler:"), didReceive, "v@:@@@?")
        bridge.classAddMethod(delegateClass, bridge.selRegisterName("userNotificationCenter:willPresentNotification:withCompletionHandler:"), willPresent, "v@:@@@?")
        bridge.objcRegisterClassPair(delegateClass)
        // The center does not retain its delegate; this instance is never released.
        sendVoid(shared, "setDelegate:", send(send(delegateClass, "alloc"), "init"))
        sendVoid(shared, "removeAllDeliveredNotifications")

        // A global block (isa, flags, reserved, invoke, descriptor{reserved, size}).
        val descriptor = Memory(16).apply {
            setLong(0, 0)
            setLong(8, 32)
        }
        val block = Memory(32).apply {
            setPointer(0, bridge.globalBlockIsa())
            setInt(8, BLOCK_IS_GLOBAL)
            setInt(12, 0)
            setPointer(BLOCK_INVOKE_OFFSET, CallbackReference.getFunctionPointer(authorizationBlockInvoke))
            setPointer(24, descriptor)
        }
        pinned += descriptor
        authorizationBlock = block
        center = shared
        return shared
    }

    fun usable(): Boolean = try {
        onWorker { center() != null }
    } catch (e: Throwable) {
        AmberLogger.d("MacNotifications", "notification center unavailable: ${e.message}")
        false
    }

    fun authorized(waitMs: Long = 500): Boolean = try {
        val answered = CountDownLatch(1)
        val asked = onWorker {
            val shared = center() ?: return@onWorker false
            authorizationAnswered = answered
            sendVoid(shared, "requestAuthorizationWithOptions:completionHandler:", AUTHORIZATION_ALERT, authorizationBlock)
            true
        }
        asked && answered.await(waitMs, TimeUnit.MILLISECONDS) && granted
    } catch (e: Throwable) {
        AmberLogger.d("MacNotifications", "notification authorization failed: ${e.message}")
        false
    }

    fun show(
        title: String,
        message: String,
        actions: List<Pair<String, String>>,
        identifier: String = UUID.randomUUID().toString(),
        onAction: (String) -> Unit,
    ): () -> Unit {
        val id = identifier.ifBlank { UUID.randomUUID().toString() }
        onWorker {
            val shared = center() ?: throw IllegalStateException("no notification center")
            val content = send(send(cls("UNMutableNotificationContent"), "alloc"), "init")
            try {
                sendVoid(content, "setTitle:", nsString(title))
                sendVoid(content, "setBody:", nsString(message))
                if (actions.isNotEmpty()) sendVoid(content, "setCategoryIdentifier:", nsString(category(shared, actions)))
                val request = send(cls("UNNotificationRequest"), "requestWithIdentifier:content:trigger:", nsString(id), content, null)
                rememberHandler(id, onAction)
                sendVoid(shared, "addNotificationRequest:withCompletionHandler:", request, null)
            } finally {
                sendVoid(content, "release")
            }
        }
        return {
            removeHandler(id)
            try {
                worker.submit {
                    val pool = bridge.autoreleasePoolPush()
                    try {
                        val ids = nsArray(listOf(nsString(id)))
                        sendVoid(center, "removePendingNotificationRequestsWithIdentifiers:", ids)
                        sendVoid(center, "removeDeliveredNotificationsWithIdentifiers:", ids)
                    } finally {
                        bridge.autoreleasePoolPop(pool)
                    }
                }.get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: Exception) {
                AmberLogger.d("MacNotifications", "closing notification failed: ${e.message}")
            }
        }
    }

    private fun category(shared: Pointer, actions: List<Pair<String, String>>): String {
        categories.entries.firstOrNull { it.value == actions }?.let { return it.key }
        val id = categoryId(actions)
        categories[id] = actions
        val all = categories.map { (categoryId, buttons) ->
            val unActions = buttons.map { (key, label) ->
                send(cls("UNNotificationAction"), "actionWithIdentifier:title:options:", nsString(key), nsString(label), 0L)
            }
            send(cls("UNNotificationCategory"), "categoryWithIdentifier:actions:intentIdentifiers:options:", nsString(categoryId), nsArray(unActions), nsArray(emptyList()), 0L)
        }
        sendVoid(shared, "setNotificationCategories:", send(cls("NSSet"), "setWithArray:", nsArray(all)))
        return id
    }

    internal fun categoryId(actions: List<Pair<String, String>>): String = "amber.request." + actions.joinToString("|") { "${it.first}=${it.second}" }.hashCode().toUInt().toString(16)

    private fun clicked(response: Pointer) {
        val action = string(send(response, "actionIdentifier"))
        val id = string(send(send(send(response, "notification"), "request"), "identifier"))
        val handler = removeHandler(id) ?: return
        callbacks.execute { handler(if (action == APPLE_DEFAULT_ACTION) DEFAULT_ACTION else action) }
    }
}
