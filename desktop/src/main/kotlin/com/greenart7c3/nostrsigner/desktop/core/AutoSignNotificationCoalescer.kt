package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.SignerType
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

const val AUTO_SIGN_SUMMARY_REPLACE_KEY = "amber.autosign.summary"
const val AUTO_SIGN_FLUSH_INTERVAL_MS = 1_500L
const val AUTO_SIGN_SUMMARY_INITIAL_DELAY_MS = 250L
const val AUTO_SIGN_BURST_WINDOW_MS = 5_000L
const val AUTO_SIGN_MAX_INDIVIDUAL_PER_WINDOW = 3
const val AUTO_SIGN_COALESCE_RESET_MS = 30_000L

data class AutoSignCoalesceKey(
    val accountNpub: String,
    val appKey: String,
    val type: SignerType,
    val kind: Int?,
) {
    val replaceKey: String
        get() {
            val raw = "$accountNpub|$appKey|${type.name}|${kind ?: -1}"
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            val hex = digest.take(8).joinToString("") { "%02x".format(it) }
            return "amber.autosign.$hex"
        }
}

data class AutoSignDelivery(
    val replaceKey: String,
    val title: String,
    val message: String,
    val replaces: Notifier.Notification?,
)

class AutoSignNotificationCoalescer(
    private val flushIntervalMs: Long = AUTO_SIGN_FLUSH_INTERVAL_MS,
    private val summaryInitialDelayMs: Long = AUTO_SIGN_SUMMARY_INITIAL_DELAY_MS,
    private val burstWindowMs: Long = AUTO_SIGN_BURST_WINDOW_MS,
    private val maxIndividualPerWindow: Int = AUTO_SIGN_MAX_INDIVIDUAL_PER_WINDOW,
    private val coalesceResetMs: Long = AUTO_SIGN_COALESCE_RESET_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val accountsProvider: () -> List<AccountRecord> = { AccountsStore.accounts.value },
    private val deliver: (AutoSignDelivery) -> Notifier.Notification?,
) {
    private class KeySlot(
        val key: AutoSignCoalesceKey,
        initialEvent: AutoSignedEvent,
        now: Long,
        val generation: Long,
    ) {
        var count: Int = 1
        var latestEvent: AutoSignedEvent = initialEvent
        var dirty: Boolean = true
        var lastEventAt: Long = now
        var lastPostedAt: Long = Long.MIN_VALUE
        var handle: Notifier.Notification? = null
    }

    private class OverflowSlot(
        initialEvent: AutoSignedEvent,
        val firstQueuedAt: Long,
        val generation: Long,
    ) {
        var count: Int = 1
        var latestEvent: AutoSignedEvent = initialEvent
        val appTitles: LinkedHashSet<String> = linkedSetOf(initialEvent.notificationTitle())
        val accountNpubs: LinkedHashSet<String> = linkedSetOf(initialEvent.account.npub)
        var dirty: Boolean = true
        var lastEventAt: Long = firstQueuedAt
        var lastPostedAt: Long = Long.MIN_VALUE
        var handle: Notifier.Notification? = null
    }

    private sealed interface DispatchTarget {
        data class Individual(val key: AutoSignCoalesceKey) : DispatchTarget
        data object Overflow : DispatchTarget
    }

    private data class PendingDispatch(
        val target: DispatchTarget,
        val generation: Long,
        val delivery: AutoSignDelivery,
    )

    private val lock = Any()
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val keySlots = LinkedHashMap<AutoSignCoalesceKey, KeySlot>()
    private val windowOpenTimestamps = ArrayDeque<Long>()
    private var overflowSlot: OverflowSlot? = null
    private var nextGeneration = 0L

    fun enqueue(event: AutoSignedEvent) {
        synchronized(lock) {
            val now = clock()
            pruneExpired(now)
            val key = AutoSignCoalesceKey(event.account.npub, event.appKey, event.type, event.kind)
            val existing = keySlots[key]
            when {
                existing != null -> {
                    existing.count += 1
                    existing.latestEvent = event
                    existing.lastEventAt = now
                    existing.dirty = true
                }
                windowOpenTimestamps.size < maxIndividualPerWindow -> {
                    windowOpenTimestamps.addLast(now)
                    keySlots[key] = KeySlot(
                        key = key,
                        initialEvent = event,
                        now = now,
                        generation = ++nextGeneration,
                    )
                }
                else -> foldIntoOverflow(event, now)
            }
        }
        wakeup.trySend(Unit)
    }

    suspend fun run() {
        while (true) {
            drainDue()
            val delayMs = nextDueDelayMs()
            if (delayMs == null) {
                wakeup.receive()
            } else if (delayMs > 0L) {
                withTimeoutOrNull(delayMs) { wakeup.receive() }
            }
        }
    }

    internal fun drainDue(now: Long? = null): Int {
        var delivered = 0
        while (true) {
            val currentNow = now ?: clock()
            val dispatch = pollNextDue(currentNow) ?: return delivered
            val posted = try {
                deliver(dispatch.delivery)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AmberLogger.d("AutoSignCoalescer", "delivery failed: ${e.message}")
                null
            }
            if (posted != null) {
                attachHandle(dispatch.target, dispatch.generation, posted)
            }
            delivered += 1
        }
    }

    internal fun nextDueDelayMs(now: Long = clock()): Long? = synchronized(lock) {
        pruneExpired(now)
        var earliestDueAt: Long? = null
        keySlots.values.forEach { slot ->
            if (slot.dirty) {
                val due = keyDueAt(slot, now)
                if (earliestDueAt == null || due < earliestDueAt) earliestDueAt = due
            }
        }
        overflowSlot?.takeIf { it.dirty }?.let { overflow ->
            val due = overflowDueAt(overflow)
            if (earliestDueAt == null || due < earliestDueAt) earliestDueAt = due
        }
        earliestDueAt?.let { (it - now).coerceAtLeast(0L) }
    }

    private fun foldIntoOverflow(event: AutoSignedEvent, now: Long) {
        val current = overflowSlot
        if (current == null) {
            overflowSlot = OverflowSlot(
                initialEvent = event,
                firstQueuedAt = now,
                generation = ++nextGeneration,
            )
        } else {
            current.count += 1
            current.latestEvent = event
            current.appTitles += event.notificationTitle()
            current.accountNpubs += event.account.npub
            current.lastEventAt = now
            current.dirty = true
        }
    }

    private fun pruneExpired(now: Long) {
        while (windowOpenTimestamps.isNotEmpty() && now - windowOpenTimestamps.first() >= burstWindowMs) {
            windowOpenTimestamps.removeFirst()
        }
        val iterator = keySlots.entries.iterator()
        while (iterator.hasNext()) {
            val slot = iterator.next().value
            if (!slot.dirty && now - slot.lastEventAt >= coalesceResetMs) {
                iterator.remove()
            }
        }
        overflowSlot?.let { overflow ->
            if (!overflow.dirty && now - overflow.lastEventAt >= coalesceResetMs) {
                overflowSlot = null
            }
        }
    }

    private fun keyDueAt(slot: KeySlot, now: Long): Long = if (slot.lastPostedAt == Long.MIN_VALUE) {
        now
    } else {
        slot.lastPostedAt + flushIntervalMs
    }

    private fun overflowDueAt(overflow: OverflowSlot): Long = if (overflow.lastPostedAt == Long.MIN_VALUE) {
        overflow.firstQueuedAt + summaryInitialDelayMs
    } else {
        overflow.lastPostedAt + flushIntervalMs
    }

    private fun pollNextDue(now: Long): PendingDispatch? {
        val accounts = accountsProvider()
        return synchronized(lock) {
            pruneExpired(now)
            var chosenSlot: KeySlot? = null
            var chosenDueAt = Long.MAX_VALUE
            keySlots.values.forEach { slot ->
                if (slot.dirty) {
                    val due = keyDueAt(slot, now)
                    if (due <= now && due < chosenDueAt) {
                        chosenSlot = slot
                        chosenDueAt = due
                    }
                }
            }
            val overflow = overflowSlot?.takeIf { it.dirty }
            val overflowDue = overflow?.let(::overflowDueAt) ?: Long.MAX_VALUE
            when {
                chosenSlot != null && chosenDueAt <= overflowDue -> buildKeyDispatch(chosenSlot, now, accounts)
                overflow != null && overflowDue <= now -> buildOverflowDispatch(overflow, now, accounts)
                else -> null
            }
        }
    }

    private fun buildKeyDispatch(slot: KeySlot, now: Long, accounts: List<AccountRecord>): PendingDispatch {
        slot.dirty = false
        slot.lastPostedAt = now
        val delivery = AutoSignDelivery(
            replaceKey = slot.key.replaceKey,
            title = slot.latestEvent.notificationTitle(),
            message = slot.latestEvent.notificationMessage(accounts, count = slot.count),
            replaces = slot.handle,
        )
        return PendingDispatch(DispatchTarget.Individual(slot.key), slot.generation, delivery)
    }

    private fun buildOverflowDispatch(overflow: OverflowSlot, now: Long, accounts: List<AccountRecord>): PendingDispatch {
        overflow.dirty = false
        overflow.lastPostedAt = now
        val (title, message) = formatAutoSignOverflowNotification(
            count = overflow.count,
            latestEvent = overflow.latestEvent,
            appTitles = overflow.appTitles.toSet(),
            accountNpubs = overflow.accountNpubs.toSet(),
            accounts = accounts,
        )
        val delivery = AutoSignDelivery(
            replaceKey = AUTO_SIGN_SUMMARY_REPLACE_KEY,
            title = title,
            message = message,
            replaces = overflow.handle,
        )
        return PendingDispatch(DispatchTarget.Overflow, overflow.generation, delivery)
    }

    private fun attachHandle(target: DispatchTarget, generation: Long, handle: Notifier.Notification) {
        synchronized(lock) {
            when (target) {
                is DispatchTarget.Individual -> {
                    val slot = keySlots[target.key]
                    if (slot != null && slot.generation == generation) {
                        slot.handle = handle
                    }
                }
                DispatchTarget.Overflow -> {
                    val slot = overflowSlot
                    if (slot != null && slot.generation == generation) {
                        slot.handle = handle
                    }
                }
            }
        }
    }
}
