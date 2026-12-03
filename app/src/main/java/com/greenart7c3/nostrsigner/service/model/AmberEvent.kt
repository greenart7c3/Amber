package com.greenart7c3.nostrsigner.service.model

import androidx.compose.runtime.Immutable
import com.greenart7c3.nostrsigner.common.nip55.parseNip55EventJson
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.HexKey
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip02FollowList.tags.ContactTag

@Immutable
open class AmberEvent(
    var id: HexKey,
    var pubKey: HexKey,
    val createdAt: Long,
    val kind: Int,
    val tags: Array<Array<String>>,
    val content: String,
    val sig: HexKey,
) {
    fun relay(): String = tags.filter { it.size > 1 && it[0] == "relay" }.map { it[1] }.first()

    fun verifiedFollowKeySet(): Set<HexKey> = tags.mapNotNullTo(HashSet(), ContactTag::parseValidKey)

    fun toEvent(): Event = Event(
        id,
        pubKey,
        createdAt,
        kind,
        tags,
        content,
        sig,
    )

    companion object {
        fun fromJson(json: String): AmberEvent = parseNip55EventJson(json).let {
            AmberEvent(
                id = it.id,
                pubKey = it.pubKey,
                createdAt = it.createdAt,
                kind = it.kind,
                tags = it.tags,
                content = it.content,
                sig = it.sig,
            )
        }

        fun relay(event: Event): String? = event.tags.filter { it.size > 1 && it[0] == "relay" }.map { it[1] }.firstOrNull()

        fun relay(event: EventTemplate<Event>): String? = event.tags.filter { it.size > 1 && it[0] == "relay" }.map { it[1] }.firstOrNull()
    }
}
