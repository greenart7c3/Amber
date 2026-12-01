package com.greenart7c3.nostrsigner.relays

const val MAX_RELAYS_LISTED_IN_NOTIFICATION = 6

data class RelayStatusRow(
    val name: String,
    val connected: Boolean,
    val sent: Long,
    val failed: Long,
    val errors: Long,
) {
    val needsAttention: Boolean get() = !connected || failed > 0 || errors > 0
}

data class RelayStatusSummary(
    val sent: Long,
    val failed: Long,
    val errors: Long,
    val listed: List<RelayStatusRow>,
    val notListed: Int,
)

fun summarizeRelayStatus(
    rows: List<RelayStatusRow>,
    maxListed: Int = MAX_RELAYS_LISTED_IN_NOTIFICATION,
): RelayStatusSummary {
    val needingAttention = rows
        .filter { it.needsAttention }
        .sortedWith(
            compareBy<RelayStatusRow> { it.connected }
                .thenByDescending { it.failed + it.errors }
                .thenBy { it.name },
        )
    val listed = needingAttention.take(maxListed)
    return RelayStatusSummary(
        sent = rows.sumOf { it.sent },
        failed = rows.sumOf { it.failed },
        errors = rows.sumOf { it.errors },
        listed = listed,
        notListed = needingAttention.size - listed.size,
    )
}
