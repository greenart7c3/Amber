package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.desktop.core.AUTO_SIGN_COALESCE_RESET_MS
import com.greenart7c3.nostrsigner.desktop.core.AUTO_SIGN_FLUSH_INTERVAL_MS
import com.greenart7c3.nostrsigner.desktop.core.AUTO_SIGN_SUMMARY_INITIAL_DELAY_MS
import com.greenart7c3.nostrsigner.desktop.core.AUTO_SIGN_SUMMARY_REPLACE_KEY
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountRecord
import com.greenart7c3.nostrsigner.desktop.core.AutoSignDelivery
import com.greenart7c3.nostrsigner.desktop.core.AutoSignNotificationCoalescer
import com.greenart7c3.nostrsigner.desktop.core.AutoSignedEvent
import com.greenart7c3.nostrsigner.desktop.core.BuildVariant
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.Notifier
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class AutoSignNotificationCoalescerTest {
    companion object {
        private lateinit var primaryAccount: DesktopAccount
        private lateinit var secondaryAccount: DesktopAccount

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val tmp = File.createTempFile("amber-autosign-coalescer", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
            primaryAccount = runBlocking { AccountManager.addAccount(KeyPair(), name = "Primary") }
            secondaryAccount = runBlocking { AccountManager.addAccount(KeyPair(), name = "Secondary") }
        }
    }

    private fun event(
        kind: Int? = 1,
        type: SignerType = SignerType.SIGN_EVENT,
        appKey: String = "app-1",
        appName: String = "Amethyst",
        preview: String? = "hello",
        account: DesktopAccount = primaryAccount,
    ) = AutoSignedEvent(
        account = account,
        appKey = appKey,
        appName = appName,
        type = type,
        kind = kind,
        eventPreview = preview,
    )

    @Test
    fun singleEventPostsImmediatelyWithCountOne() {
        var now = 1_000L
        val deliveries = mutableListOf<AutoSignDelivery>()
        val coalescer = AutoSignNotificationCoalescer(
            clock = { now },
            accountsProvider = { listOf(AccountRecord(primaryAccount.npub, "Primary")) },
            deliver = {
                deliveries += it
                Notifier.Notification(tracked = false, dbusId = 10L) {}
            },
        )

        coalescer.enqueue(event(kind = 1, preview = "first note"))
        assertEquals(0L, coalescer.nextDueDelayMs())
        assertEquals(1, coalescer.drainDue())
        assertNull(coalescer.nextDueDelayMs())
        assertEquals(1, deliveries.size)
        assertEquals("Amethyst", deliveries[0].title)
        assertEquals("Auto-signed Short text note (kind 1)\nfirst note", deliveries[0].message)
        assertNull(deliveries[0].replaces)
    }

    @Test
    fun twoHundredRapidEventsForSameKeyProduceImmediateAndSingleTrailingReplacement() {
        var now = 10_000L
        val deliveries = mutableListOf<AutoSignDelivery>()
        val handles = mutableListOf<Notifier.Notification>()
        val coalescer = AutoSignNotificationCoalescer(
            clock = { now },
            accountsProvider = { listOf(AccountRecord(primaryAccount.npub, "Primary")) },
            deliver = {
                deliveries += it
                Notifier.Notification(tracked = false, dbusId = handles.size + 1L) {}.also(handles::add)
            },
        )

        coalescer.enqueue(event(kind = 1, preview = "note #1"))
        assertEquals(1, coalescer.drainDue())

        for (i in 2..200) {
            now += 1L
            coalescer.enqueue(event(kind = 1, preview = "note #$i"))
            assertEquals(0, coalescer.drainDue())
        }

        val remaining = coalescer.nextDueDelayMs()
        assertTrue(remaining != null && remaining > 0L)

        now = 10_000L + AUTO_SIGN_FLUSH_INTERVAL_MS
        assertEquals(1, coalescer.drainDue())
        assertNull(coalescer.nextDueDelayMs())

        assertEquals(2, deliveries.size)
        assertEquals("Auto-signed Short text note (kind 1)\nnote #1", deliveries[0].message)
        assertEquals("Auto-signed Short text note (kind 1) (200x)\nnote #200", deliveries[1].message)
        assertEquals(deliveries[0].replaceKey, deliveries[1].replaceKey)
        assertSame(handles[0], deliveries[1].replaces)
    }

    @Test
    fun sustainedBurstProducesPeriodicInPlaceCountUpdates() {
        var now = 5_000L
        val deliveries = mutableListOf<AutoSignDelivery>()
        val handles = mutableListOf<Notifier.Notification>()
        val coalescer = AutoSignNotificationCoalescer(
            clock = { now },
            accountsProvider = { listOf(AccountRecord(primaryAccount.npub, "Primary")) },
            deliver = {
                deliveries += it
                Notifier.Notification(tracked = false, dbusId = handles.size + 1L) {}.also(handles::add)
            },
        )

        coalescer.enqueue(event(kind = 1, preview = "n1"))
        coalescer.drainDue()

        repeat(14) { idx ->
            now += 10L
            coalescer.enqueue(event(kind = 1, preview = "n${idx + 2}"))
        }
        now = 5_000L + AUTO_SIGN_FLUSH_INTERVAL_MS
        assertEquals(1, coalescer.drainDue())

        repeat(15) { idx ->
            now += 10L
            coalescer.enqueue(event(kind = 1, preview = "n${idx + 16}"))
        }
        now = 5_000L + AUTO_SIGN_FLUSH_INTERVAL_MS * 2
        assertEquals(1, coalescer.drainDue())

        assertEquals(3, deliveries.size)
        assertTrue(deliveries[0].message.startsWith("Auto-signed Short text note (kind 1)\n"))
        assertTrue(deliveries[1].message.startsWith("Auto-signed Short text note (kind 1) (15x)\n"))
        assertTrue(deliveries[2].message.startsWith("Auto-signed Short text note (kind 1) (30x)\n"))
        assertSame(handles[0], deliveries[1].replaces)
        assertSame(handles[1], deliveries[2].replaces)
    }

    @Test
    fun idleResetAfterCoalesceWindowStartsFreshCountWithoutStaleHandle() {
        var now = 1_000L
        val deliveries = mutableListOf<AutoSignDelivery>()
        val coalescer = AutoSignNotificationCoalescer(
            clock = { now },
            accountsProvider = { listOf(AccountRecord(primaryAccount.npub, "Primary")) },
            deliver = {
                deliveries += it
                Notifier.Notification(tracked = false, dbusId = deliveries.size.toLong()) {}
            },
        )

        coalescer.enqueue(event(kind = 1, preview = "old"))
        coalescer.drainDue()

        now += AUTO_SIGN_COALESCE_RESET_MS
        coalescer.enqueue(event(kind = 1, preview = "fresh"))
        assertEquals(1, coalescer.drainDue())

        assertEquals(2, deliveries.size)
        assertEquals("Auto-signed Short text note (kind 1)\nfresh", deliveries[1].message)
        assertNull(deliveries[1].replaces)
    }

    @Test
    fun multiKindBurstKeepsFirstThreeIndividualAndFoldsOverflowIntoSummary() {
        var now = 20_000L
        val deliveries = mutableListOf<AutoSignDelivery>()
        val coalescer = AutoSignNotificationCoalescer(
            clock = { now },
            accountsProvider = { listOf(AccountRecord(primaryAccount.npub, "Primary")) },
            deliver = {
                deliveries += it
                Notifier.Notification(tracked = false, dbusId = deliveries.size.toLong()) {}
            },
        )

        val burstKinds = listOf(1, 0, 3, 5, 6, 7, 10002, 22242, 30023, 9734, 1984, 99999)
        burstKinds.forEach { k ->
            coalescer.enqueue(event(kind = k, appName = "BurstDemo", preview = "k$k"))
        }
        repeat(4) { idx ->
            coalescer.enqueue(event(kind = 1, appName = "BurstDemo", preview = "note ${idx + 2}"))
        }

        assertEquals(3, coalescer.drainDue())
        assertEquals(AUTO_SIGN_SUMMARY_INITIAL_DELAY_MS, coalescer.nextDueDelayMs())

        now += AUTO_SIGN_SUMMARY_INITIAL_DELAY_MS
        assertEquals(1, coalescer.drainDue())
        assertEquals(4, deliveries.size)
        assertTrue(deliveries[0].message.startsWith("Auto-signed Short text note (kind 1) (5x)"))
        assertEquals(AUTO_SIGN_SUMMARY_REPLACE_KEY, deliveries[3].replaceKey)
        assertEquals("BurstDemo", deliveries[3].title)
        assertEquals("9 auto-signed requests", deliveries[3].message)
    }

    @Test
    fun multiAppOverflowUsesAppVariantTitleAndSingleOverflowEventFormatsNormally() {
        var now = 30_000L
        val deliveries = mutableListOf<AutoSignDelivery>()
        val coalescer = AutoSignNotificationCoalescer(
            clock = { now },
            accountsProvider = {
                listOf(
                    AccountRecord(primaryAccount.npub, "Primary"),
                    AccountRecord(secondaryAccount.npub, "Secondary"),
                )
            },
            deliver = {
                deliveries += it
                Notifier.Notification(tracked = false, dbusId = deliveries.size.toLong()) {}
            },
        )

        coalescer.enqueue(event(kind = 1, appKey = "a1", appName = "App1"))
        coalescer.enqueue(event(kind = 7, appKey = "a1", appName = "App1"))
        coalescer.enqueue(event(kind = 6, appKey = "a1", appName = "App1"))
        coalescer.enqueue(event(kind = 99999, appKey = "a2", appName = "App2", preview = null))
        assertEquals(3, coalescer.drainDue())

        now += AUTO_SIGN_SUMMARY_INITIAL_DELAY_MS
        assertEquals(1, coalescer.drainDue())
        assertEquals("App2", deliveries[3].title)
        assertTrue(deliveries[3].message.startsWith("Auto-signed: Event kind 99999"))

        coalescer.enqueue(event(kind = 10002, appKey = "a3", appName = "App3", account = secondaryAccount))
        now += AUTO_SIGN_FLUSH_INTERVAL_MS
        assertEquals(1, coalescer.drainDue())
        assertEquals(BuildVariant.appName, deliveries[4].title)
        assertEquals("2 auto-signed requests", deliveries[4].message)
    }

    @Test
    fun runDeliversSequentiallyAndCapturesEventsArrivingMidDelivery() = runBlocking {
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val deliveries = CopyOnWriteArrayList<AutoSignDelivery>()
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondDelivered = CountDownLatch(1)

        val coalescer = AutoSignNotificationCoalescer(
            flushIntervalMs = 20L,
            accountsProvider = { listOf(AccountRecord(primaryAccount.npub, "Primary")) },
            deliver = { delivery ->
                val active = inFlight.incrementAndGet()
                maxInFlight.accumulateAndGet(active, ::maxOf)
                try {
                    deliveries += delivery
                    if (deliveries.size == 1) {
                        firstEntered.countDown()
                        releaseFirst.await(2, TimeUnit.SECONDS)
                    } else {
                        secondDelivered.countDown()
                    }
                    Notifier.Notification(tracked = false, dbusId = deliveries.size.toLong()) {}
                } finally {
                    inFlight.decrementAndGet()
                }
            },
        )

        val job = launch(Dispatchers.Default) { coalescer.run() }
        try {
            coalescer.enqueue(event(kind = 1, preview = "first"))
            assertTrue(firstEntered.await(2, TimeUnit.SECONDS))

            repeat(25) { idx ->
                coalescer.enqueue(event(kind = 1, preview = "mid-${idx + 2}"))
            }
            releaseFirst.countDown()

            assertTrue(secondDelivered.await(2, TimeUnit.SECONDS))
            assertEquals(1, maxInFlight.get())
            assertEquals(2, deliveries.size)
            assertEquals("Auto-signed Short text note (kind 1) (26x)\nmid-26", deliveries[1].message)
        } finally {
            job.cancelAndJoin()
        }
    }
}
