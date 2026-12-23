package com.greenart7c3.nostrsigner.common.relays

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.common.textOf
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

class LocalRelayLimiters(
    val unapprovedEventSender: SenderRateLimiter = SenderRateLimiter(),
    val perConnectionCommand: SenderRateLimiter = SenderRateLimiter(
        capacity = 60,
        windowSeconds = 60,
        aggregateCapacity = 240,
    ),
)

class LocalRelayCommandHandler(
    private val connectionId: Long,
    private val store: LocalRelayEventStore,
    private val limiters: LocalRelayLimiters,
    private val approvedSenders: () -> Set<String>,
    private val send: (String) -> Unit,
    private val close: () -> Unit,
    private val onNewEvent: (LocalRelayStoredEvent) -> Unit = {},
    private val recordUnstoredEphemeral: ((String) -> Boolean)? = null,
    private val eventRejectionReason: () -> String? = { null },
) {
    private val subscriptions = ConcurrentHashMap<String, List<LocalRelayFilter>>()

    fun activeSubscriptionCount(): Int = subscriptions.size

    fun maybeDeliver(event: LocalRelayStoredEvent) {
        for ((subId, filters) in subscriptions) {
            if (filters.any { it.matches(event) }) send(eventMessage(subId, event.raw))
        }
    }

    fun handleCommand(
        text: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val parsed = try {
            AmberJson.parse(text)
        } catch (_: Exception) {
            answerMalformedOrDropWhenOverBudget("invalid JSON", nowMs)
            return
        }
        val node = parsed.asJsonArrayOrNull()
        if (node.isNullOrEmpty()) {
            answerMalformedOrDropWhenOverBudget("a command must be a non-empty array", nowMs)
            return
        }
        when (node[0].textOf() ?: "") {
            "EVENT" -> handleEvent(node, nowMs)
            "REQ" -> handleReq(node, nowMs)
            "CLOSE" -> handleClose(node)
            else -> answerMalformedOrDropWhenOverBudget("unknown command", nowMs)
        }
    }

    private fun answerMalformedOrDropWhenOverBudget(
        message: String,
        nowMs: Long,
    ) {
        if (limiters.perConnectionCommand.allow("bad|$connectionId", nowMs)) {
            send(notice(message))
        } else {
            send(notice("rate limited"))
            close()
        }
    }

    private fun handleEvent(
        command: JsonArray,
        nowMs: Long,
    ) {
        val eventNode = command.getOrNull(1).asJsonObjectOrNull()
        val eventId = eventNode?.get("id").stringValueOrNull() ?: ""
        if (eventNode == null) {
            send(ok(eventId, false, "invalid: event must be an object"))
            return
        }
        val rejection = eventRejectionReason()
        if (rejection != null) {
            send(ok(eventId, false, rejection))
            return
        }
        val raw = eventNode.toString()
        val event = Event.fromJsonOrNull(raw) ?: run {
            send(ok(eventId, false, "invalid: event could not be parsed"))
            return
        }
        if (event.pubKey !in approvedSenders() && !limiters.unapprovedEventSender.allow(event.pubKey, nowMs)) {
            send(ok(event.id, false, "rate limited"))
            return
        }
        if (!event.verify()) {
            send(ok(event.id, false, "invalid: id or signature verification failed"))
            return
        }
        val stored = LocalRelayStoredEvent(
            id = event.id,
            raw = raw,
            createdAt = event.createdAt,
            kind = event.kind,
            pubKey = event.pubKey,
            filterableTags = event.filterableTagValues(),
        )
        val isNew = if (recordUnstoredEphemeral != null && event.kind in EPHEMERAL_KINDS) {
            recordUnstoredEphemeral.invoke(event.id)
        } else {
            synchronized(store) { store.addIfNew(stored) }
        }
        send(ok(event.id, true, ""))
        if (isNew) {
            onNewEvent(stored)
        }
    }

    private fun handleReq(
        command: JsonArray,
        nowMs: Long,
    ) {
        if (!limiters.perConnectionCommand.allow("req|$connectionId", nowMs)) {
            send(notice("rate limited"))
            return
        }
        val subId = command.getOrNull(1).stringValueOrNull()
        if (subId.isNullOrEmpty()) {
            send(notice("REQ needs a subscription id"))
            return
        }
        val filters = command.drop(2).mapNotNull { it.asJsonObjectOrNull()?.let(LocalRelayFilter::of) }
        if (filters.isEmpty()) {
            send(notice("REQ needs at least one filter"))
            return
        }
        if (!subscriptions.containsKey(subId) && subscriptions.size >= MAX_SUBSCRIPTIONS_PER_CLIENT) {
            send(notice("too many subscriptions"))
            return
        }
        subscriptions[subId] = filters
        val matches = synchronized(store) { store.query(filters) }
        matches.forEach { send(eventMessage(subId, it.raw)) }
        send(eose(subId))
    }

    private fun handleClose(command: JsonArray) {
        val subId = command.getOrNull(1).textOf() ?: return
        subscriptions.remove(subId)
    }

    private fun Event.filterableTagValues(): Map<String, List<String>> = buildMap {
        for (tag in tags) {
            if (tag.size > 1 && tag[0].length == 1) {
                merge(tag[0].lowercase(), listOf(tag[1])) { old, extra -> old + extra }
            }
        }
    }

    private fun notice(message: String): String = JsonArray(listOf(JsonPrimitive("NOTICE"), JsonPrimitive(message))).toString()

    private fun ok(
        eventId: String,
        accepted: Boolean,
        message: String,
    ): String = JsonArray(listOf(JsonPrimitive("OK"), JsonPrimitive(eventId), JsonPrimitive(accepted), JsonPrimitive(message))).toString()

    private fun eose(subId: String): String = JsonArray(listOf(JsonPrimitive("EOSE"), JsonPrimitive(subId))).toString()

    private fun eventMessage(
        subId: String,
        rawEvent: String,
    ): String = "[\"EVENT\",${JsonPrimitive(subId)},$rawEvent]"

    companion object {
        const val MAX_SUBSCRIPTIONS_PER_CLIENT = 20
        private val EPHEMERAL_KINDS = 20000..29999
    }
}
