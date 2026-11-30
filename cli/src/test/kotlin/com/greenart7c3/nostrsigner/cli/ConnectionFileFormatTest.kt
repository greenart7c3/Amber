package com.greenart7c3.nostrsigner.cli

import com.greenart7c3.nostrsigner.common.AmberJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ConnectionFileFormatTest {
    private val writtenByTheJacksonBuild = """
        {
          "version" : 1,
          "profiles" : {
            "default" : {
              "clientPrivKey" : "ck",
              "signerPubKey" : "sp",
              "userPubKey" : "up",
              "relays" : [ "wss://r/" ],
              "name" : "amber-cli",
              "pairedAt" : 1700000000,
              "pendingSecret" : ""
            },
            "pending" : {
              "clientPrivKey" : "ck2",
              "signerPubKey" : "",
              "userPubKey" : "",
              "relays" : [ ],
              "name" : "amber-cli",
              "pairedAt" : 0,
              "pendingSecret" : "sec"
            }
          }
        }
    """.trimIndent()

    private val expected = ConnectionFile(
        version = 1,
        profiles = mapOf(
            "default" to SavedConnection("ck", "sp", "up", listOf("wss://r/"), "amber-cli", 1700000000, ""),
            "pending" to SavedConnection(clientPrivKey = "ck2", pendingSecret = "sec"),
        ),
    )

    @Test
    fun aConnectionsFileFromTheJacksonBuildStillReads() {
        assertEquals(expected, AmberJson.decode<ConnectionFile>(writtenByTheJacksonBuild))
    }

    @Test
    fun theFileRoundTripsWithoutTheComputedPairedFlag() {
        val written = AmberJson.encodePretty(expected)
        assertFalse(written.contains("isPaired"))
        assertEquals(expected, AmberJson.decode<ConnectionFile>(written))
    }
}
