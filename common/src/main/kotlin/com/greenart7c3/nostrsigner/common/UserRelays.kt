package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.isLocalHost
import com.vitorpamplona.quartz.nip65RelayList.AdvertisedRelayListEvent

fun AdvertisedRelayListEvent.writeRelaysReachableFromThisDevice(): List<NormalizedRelayUrl>? = allWriteRelaysNorm()?.filterNot { it.isLocalHost() }?.ifEmpty { null }
