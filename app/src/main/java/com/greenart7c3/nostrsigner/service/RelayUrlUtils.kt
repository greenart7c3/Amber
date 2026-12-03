package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.relayHostAndPort

object RelayUrlUtils {
    fun extractHostAndPort(input: String?): String = relayHostAndPort(input)
}
