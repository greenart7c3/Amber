package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.zapRequestParam
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerProtocol
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerProtocol.RpcException
import com.greenart7c3.nostrsigner.desktop.core.PendingErrors
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSignerProtocolTest {
    private val pub = KeyPair().pubKey.toHexKey()

    private val template = """{"kind":1,"content":"hi","tags":[],"created_at":1700000000}"""

    private fun codeOf(block: () -> Unit): Int = try {
        block()
        -1
    } catch (e: RpcException) {
        e.code
    }

    private fun call(method: String, params: String) = LocalSignerProtocol.toCall(LocalSignerProtocol.parseRequest("""{"id":"1","method":"$method","params":$params}"""))

    private fun codeOfCall(method: String, params: String): Int = codeOf { call(method, params) }

    @Test
    fun handshakeAdvertisesTheMethodSet() {
        val node = AmberJson.parse(LocalSignerProtocol.handshake())
        val methods = node.get("supported_methods").map { it.asText() }
        listOf(
            "get_public_key",
            "sign_event",
            "nip04_encrypt",
            "nip04_decrypt",
            "nip44_encrypt",
            "nip44_decrypt",
            "nip44v3_encrypt",
            "nip44v3_decrypt",
            "decrypt_zap_event",
            "ping",
            "disconnect",
        ).forEach { assertTrue("missing $it", it in methods) }
        assertTrue("the login is NIP-55 style, only through get_public_key", "connect" !in methods && "list_public_keys" !in methods)
        assertTrue(node.get("name").asText().startsWith("Amber"))
    }

    @Test
    fun helloCarriesDisplayHintsAndOptionalSecret() {
        assertEquals(LocalSignerProtocol.ClientHello("nak", null), LocalSignerProtocol.parseHello("""{"client":"nak"}"""))
        assertEquals(LocalSignerProtocol.ClientHello("nak", "abc"), LocalSignerProtocol.parseHello("""{"client":"nak","secret":"abc"}"""))
        assertEquals(
            LocalSignerProtocol.ClientHello("ngit", "abc", "https://ngit.dev", "https://ngit.dev/icon.png"),
            LocalSignerProtocol.parseHello("""{"client":"ngit","url":"https://ngit.dev","image":"https://ngit.dev/icon.png","secret":"abc"}"""),
        )
        val requestSentWithoutHello = """{"id":"1","method":"get_public_key","params":[]}"""
        assertNull(LocalSignerProtocol.parseHello(requestSentWithoutHello))
        assertNull("a malformed request with id but no method is not a hello", LocalSignerProtocol.parseHello("""{"id":"1"}"""))
        assertNull("a malformed object with null id is not a hello", LocalSignerProtocol.parseHello("""{"id":null}"""))
    }

    @Test
    fun malformedRequestsMapToTheSpecErrorCodes() {
        assertEquals(LocalSignerProtocol.INVALID_REQUEST, codeOf { LocalSignerProtocol.parseRequest("not json") })
        assertEquals(LocalSignerProtocol.INVALID_REQUEST, codeOf { LocalSignerProtocol.parseRequest("""{"method":"sign_event"}""") })
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOf { LocalSignerProtocol.parseRequest("""{"id":"1","method":"x","params":{}}""") })
        assertEquals(LocalSignerProtocol.METHOD_NOT_SUPPORTED, codeOfCall("sign_psbt", "[]"))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44_encrypt", """["$pub"]"""))
        assertEquals("a numeric id is accepted and echoed as text", "7", LocalSignerProtocol.parseRequest("""{"id":7,"method":"ping"}""").id)
    }

    @Test
    fun theAccountIsTheRequiredLastParam() {
        val encrypt = call("nip44_encrypt", """["$pub","hello","$pub"]""")
        assertEquals(SignerType.NIP44_ENCRYPT, encrypt.type)
        assertEquals(listOf(pub, "hello"), encrypt.params)
        assertEquals(pub, encrypt.account)
        assertEquals("there is no default account", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44_encrypt", """["$pub","hello"]"""))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("sign_event", "[$template]"))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44v3_encrypt", """["$pub",1059,"dm","aGk="]"""))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("decrypt_zap_event", "[$template]"))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("disconnect", "[]"))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("sign_event", """[$template,"$pub","$pub"]"""))
    }

    @Test
    fun pubkeysAreLowercaseHexOnly() {
        val npub = pub.hexToByteArray().toNpub()
        assertEquals("an npub account is invalid", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44_encrypt", """["$pub","hello","$npub"]"""))
        assertEquals("upper case hex is invalid", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("ping", """["${pub.uppercase()}"]"""))
        assertEquals("an npub peer is invalid", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip04_decrypt", """["$npub","x","$pub"]"""))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44v3_decrypt", """["${pub.take(63)}","1","dm","x","$pub"]"""))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("disconnect", "[1]"))
        assertTrue(LocalSignerProtocol.isHexPubKey(pub))
        assertFalse(LocalSignerProtocol.isHexPubKey(npub))
    }

    @Test
    fun pingTakesAnOptionalAccount() {
        assertNull(call("ping", "[]").account)
        assertEquals(pub, call("ping", """["$pub"]""").account)
        assertEquals(pub, call("disconnect", """["$pub"]""").account)
    }

    @Test
    fun getPublicKeyTakesOnlyTheNip55PermissionsItAsksFor() {
        val bare = call("get_public_key", "[]")
        assertEquals(SignerType.GET_PUBLIC_KEY, bare.type)
        assertNull("the login names no account", bare.account)
        assertTrue(bare.permissions.isEmpty())

        val asking = call("get_public_key", """[[{"type":"sign_event","kind":1},{"type":"nip44_encrypt"},{"type":"sign_event"},{"type":"nip","kind":99999}]]""")
        assertEquals(
            "kind-less sign_event and unknown NIPs are dropped, as from a nostrconnect URI",
            listOf(Permission("sign_event", 1, checked = false), Permission("nip44_encrypt", null, checked = false)),
            asking.permissions,
        )

        assertEquals("an account param is gone", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("get_public_key", """["$pub"]"""))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("get_public_key", "[[],[]]"))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("get_public_key", """[[{"kind":1}]]"""))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("get_public_key", """[[{"type":"sign_event","kind":"one"}]]"""))
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("get_public_key", """[["sign_event:1"]]"""))
    }

    @Test
    fun signEventTakesExactlyTheTemplateAsAnObject() {
        val request = LocalSignerProtocol.bunkerRequest("internal-1", call("sign_event", """[$template,"$pub"]"""))
        assertTrue(request is BunkerRequestSign)
        assertEquals(1, (request as BunkerRequestSign).event.kind)
        assertEquals("internal-1", request.id)

        val asString = JsonPrimitive(template).toString()
        assertEquals("a JSON string is not a template", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("sign_event", """[$asString,"$pub"]"""))
        listOf("pubkey" to "\"$pub\"", "id" to "\"${"0".repeat(64)}\"", "sig" to "\"${"0".repeat(128)}\"", "extra" to "1").forEach { (field, value) ->
            val withField = template.dropLast(1) + ""","$field":$value}"""
            assertEquals("$field is not part of a template", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("sign_event", """[$withField,"$pub"]"""))
        }
        val withoutCreatedAt = """{"kind":1,"content":"hi","tags":[]}"""
        assertEquals(LocalSignerProtocol.INVALID_PARAMS, codeOfCall("sign_event", """[$withoutCreatedAt,"$pub"]"""))
        listOf(
            """{"kind":"1","content":"hi","tags":[],"created_at":1700000000}""",
            """{"kind":-1,"content":"hi","tags":[],"created_at":1700000000}""",
            """{"kind":1.5,"content":"hi","tags":[],"created_at":1700000000}""",
            """{"kind":1,"content":123,"tags":[],"created_at":1700000000}""",
            """{"kind":1,"content":"hi","tags":"bad","created_at":1700000000}""",
            """{"kind":1,"content":"hi","tags":[[1]],"created_at":1700000000}""",
            """{"kind":1,"content":"hi","tags":[],"created_at":"1700000000"}""",
        ).forEach { badTemplate ->
            assertEquals("invalid template field type: $badTemplate", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("sign_event", """[$badTemplate,"$pub"]"""))
        }
    }

    @Test
    fun nip44v3ParamsAreValidatedInToCall() {
        val valid = call("nip44v3_encrypt", """["$pub",1059,"dm","aGk=","$pub"]""")
        assertEquals(listOf(pub, "1059", "dm", "aGk="), valid.params)
        assertEquals("non-numeric kind fails in toCall", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44v3_encrypt", """["$pub","dm","dm","aGk=","$pub"]"""))
        assertEquals("boolean kind fails in toCall", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44v3_encrypt", """["$pub",true,"dm","aGk=","$pub"]"""))
        assertEquals("numeric scope is rejected", LocalSignerProtocol.INVALID_PARAMS, codeOfCall("nip44v3_encrypt", """["$pub",1059,42,"aGk=","$pub"]"""))
    }

    @Test
    fun `decrypt_zap_event takes the zap request and the account, and carries the request second in the NIP-46 request, as Android reads it`() {
        val request = LocalSignerProtocol.bunkerRequest("internal-1", call("decrypt_zap_event", """[{"kind":9734,"content":"","tags":[],"created_at":1700000000},"$pub"]"""))
        assertEquals(2, request.params.size)
        assertEquals(9734, AmberJson.parse(request.zapRequestParam()!!).get("kind").asInt())
    }

    @Test
    fun responsesFollowTheSpecShape() {
        val okLine = LocalSignerProtocol.success("a", LocalSignerProtocol.resultNode(SignerType.GET_PUBLIC_KEY, "ff"))
        assertEquals("""{"id":"a","result":"ff","error":null}""", okLine)
        val ok = AmberJson.parse(okLine)
        assertEquals("ff", ok.get("result").asText())
        assertTrue(ok.get("error") is JsonNull)
        val errLine = LocalSignerProtocol.failure("a", 5, "user rejected")
        assertEquals("""{"id":"a","result":null,"error":{"code":5,"message":"user rejected"}}""", errLine)
        val err = AmberJson.parse(errLine)
        assertTrue(err.get("result") is JsonNull)
        assertEquals(5, err.get("error").get("code").asInt())
        assertEquals(
            """{"id":"b","result":"pk","secret":"s","error":null}""",
            LocalSignerProtocol.success("b", JsonPrimitive("pk"), secret = "s"),
        )
        assertEquals("""{"id":"c","result":true,"error":null}""", LocalSignerProtocol.success("c", JsonPrimitive(true)))
        assertEquals("""{"id":null,"result":null,"error":{"code":1,"message":"invalid JSON"}}""", LocalSignerProtocol.failure(null, 1, "invalid JSON"))
    }

    @Test
    fun anErrorThatCannotBeMatchedToARequestHasANullId() {
        assertNull(LocalSignerProtocol.idOf("not json"))
        assertNull(LocalSignerProtocol.idOf("""{"client":"late hello"}"""))
        assertNull(LocalSignerProtocol.idOf("""{"id":null,"method":"ping"}"""))
        assertNull("an id parseRequest refuses can't be matched either", LocalSignerProtocol.idOf("""{"id":true,"method":"ping"}"""))
        assertNull(LocalSignerProtocol.idOf("""{"id":{},"method":"ping"}"""))
        assertEquals("a readable id is kept", "7", LocalSignerProtocol.idOf("""{"id":7,"params":{}}"""))
        assertEquals("a", LocalSignerProtocol.idOf("""{"id":"a"}"""))
    }

    @Test
    fun engineErrorsMapToTheSpecCodes() {
        assertEquals(LocalSignerProtocol.USER_DECLINED, LocalSignerProtocol.codeFor(LocalSignerProtocol.USER_REJECTED))
        assertEquals("a prompt left unanswered is declined", LocalSignerProtocol.USER_DECLINED, LocalSignerProtocol.codeFor(PendingErrors.REQUEST_EXPIRED))
        listOf(LocalSignerProtocol.NOT_LOGGED_IN_MESSAGE, PendingErrors.APPLICATION_REMOVED, PendingErrors.ACCOUNT_REMOVED, PendingErrors.CONNECTION_REVOKED).forEach {
            assertEquals("$it ends the login", LocalSignerProtocol.NOT_LOGGED_IN, LocalSignerProtocol.codeFor(it))
        }
        assertEquals(
            "removing the pre-selected account while a login prompt waits is declined, not 'not logged in'",
            LocalSignerProtocol.USER_DECLINED,
            LocalSignerProtocol.codeFor(PendingErrors.ACCOUNT_REMOVED, isLogin = true),
        )
        assertEquals(LocalSignerProtocol.INTERNAL_ERROR, LocalSignerProtocol.codeFor("signer locked"))
    }
}
