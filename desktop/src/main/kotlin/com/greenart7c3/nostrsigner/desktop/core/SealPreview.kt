package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.textOf
import com.vitorpamplona.quartz.nip59Giftwrap.seals.SealEvent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive

internal suspend fun openSealForPreview(plaintext: String, acc: DesktopAccount): String {
    val node = plaintext.trimStart().takeIf { it.startsWith("{") }
        ?.let { runCatching { AmberJson.parse(it) }.getOrNull().asJsonObjectOrNull() }
        ?: return ""
    val kind = (node["kind"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toIntOrNull()
    if (kind != SealEvent.KIND) return ""
    val content = node["content"].textOf().orEmpty()
    return try {
        acc.decrypt(content, acc.hexKey)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        content
    }
}
