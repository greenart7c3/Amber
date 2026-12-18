package com.greenart7c3.nostrsigner.commonsui

import org.jetbrains.compose.resources.StringResource

fun hasNamedEventKindDescription(kind: Int): Boolean = Permission("sign_event", kind).description().let {
    it !is PermissionText.Resource || it.resource != Res.string.event_kind
}

fun autoSignNonEventText(typeName: String): PermissionText = when (typeName.trim().lowercase()) {
    "nip44_v3_encrypt", "nip44v3_encrypt" -> PermissionText.Resource(Res.string.encrypt_data_using_nip_44_v3)
    "nip44_v3_decrypt", "nip44v3_decrypt" -> PermissionText.Resource(Res.string.decrypt_data_using_nip_44_v3)
    else -> Permission(typeName.lowercase(), null).description()
}

fun autoSignNonEventLabel(
    typeName: String,
    resolve: (PermissionText) -> String = { it.localizedBlocking() },
): String = resolve(autoSignNonEventText(typeName))

fun autoSignKindDisplayLabel(
    kind: Int,
    resolve: (PermissionText) -> String = { it.localizedBlocking() },
): String {
    val label = resolve(Permission("sign_event", kind).description())
    return if (hasNamedEventKindDescription(kind)) "$label ($kind)" else label
}

fun formatAutoSignSummary(
    typeName: String,
    kind: Int?,
    count: Int = 1,
    resolveText: (PermissionText) -> String = { it.localizedBlocking() },
    resolveString: (StringResource, Array<out Any>) -> String = { res, args -> getStringBlocking(res, *args) },
): String {
    val normalized = typeName.trim().lowercase()
    return when {
        normalized == "sign_event" && kind != null && hasNamedEventKindDescription(kind) -> {
            val label = resolveText(Permission("sign_event", kind).description())
            if (count > 1) {
                resolveString(Res.string.auto_signed_event_kind_count, arrayOf<Any>(label, kind, count))
            } else {
                resolveString(Res.string.auto_signed_event_kind, arrayOf<Any>(label, kind))
            }
        }

        normalized == "sign_event" -> {
            val label = resolveText(Permission("sign_event", kind).description())
            formatAutoSignRequest(label, count, resolveString)
        }

        normalized == "nip44_v3_encrypt" || normalized == "nip44_v3_decrypt" -> {
            val base = autoSignNonEventLabel(normalized, resolveText)
            val label = if (kind != null) "$base (${resolveText(Permission("sign_event", kind).description())})" else base
            formatAutoSignRequest(label, count, resolveString)
        }

        else -> formatAutoSignRequest(autoSignNonEventLabel(normalized, resolveText), count, resolveString)
    }
}

private fun formatAutoSignRequest(
    label: String,
    count: Int,
    resolveString: (StringResource, Array<out Any>) -> String,
): String = if (count > 1) {
    resolveString(Res.string.auto_signed_request_count, arrayOf<Any>(label, count))
} else {
    resolveString(Res.string.auto_signed_request, arrayOf<Any>(label))
}

fun availableAutoSignEventKinds(existingKinds: Set<Int>): List<Int> = supportedKindNumbers
    .asSequence()
    .filter { it.type.equals("sign_event", ignoreCase = true) }
    .mapNotNull { it.kind }
    .distinct()
    .filterNot { it in existingKinds }
    .sorted()
    .toList()

fun mergeAutoSignKindCandidates(customKinds: List<Int>, builtInCandidates: List<Int>): List<Int> = (customKinds + builtInCandidates).distinct()

fun addCustomAutoSignKind(
    kind: Int,
    builtInCandidates: List<Int>,
    customKinds: MutableList<Int>,
    selectedKinds: MutableMap<Int, Boolean>,
) {
    if (kind !in builtInCandidates && kind !in customKinds) {
        customKinds.add(0, kind)
    }
    selectedKinds[kind] = true
}

fun matchingAutoSignEventKinds(
    kinds: List<Int>,
    search: String,
    resolve: (PermissionText) -> String = { it.localizedBlocking() },
): List<Int> = if (search.isBlank()) {
    kinds
} else {
    kinds.filter { kind ->
        resolve(Permission("sign_event", kind).description()).contains(search, ignoreCase = true) ||
            kind.toString().contains(search)
    }
}
