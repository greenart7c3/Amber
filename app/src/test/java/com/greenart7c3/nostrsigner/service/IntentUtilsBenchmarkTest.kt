package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.nip55.decodeNip55Payload
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlin.system.measureNanoTime
import org.junit.Test

class IntentUtilsBenchmarkTest {
    @Test
    fun `benchmark decodeNip55Payload - percent-encoded input`() {
        val input = "hello%20world%26param%3Dvalue"
        val iterations = 200_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                decodeNip55Payload(input)
            }
        }
        printResult("decodeNip55Payload (encoded)", iterations, elapsed)
    }

    @Test
    fun `benchmark decodeNip55Payload - long encoded JSON fragment`() {
        val input = "%7B%22kind%22%3A1%2C%22content%22%3A%22hello+world%22%7D"
        val iterations = 100_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                decodeNip55Payload(input)
            }
        }
        printResult("decodeNip55Payload (long encoded JSON fragment)", iterations, elapsed)
    }

    @Test
    fun `benchmark parsePubKey - already npub`() {
        val npub = "npub1testvalueexampleexampleexampleexampleexampleexampleexample"
        val iterations = 200_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                parsePubKey(npub)
            }
        }
        printResult("parsePubKey (npub passthrough)", iterations, elapsed)
    }

    @Test
    fun `benchmark parsePubKey - valid 32-byte hex`() {
        val hex = "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798"
        val iterations = 50_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                parsePubKey(hex)
            }
        }
        printResult("parsePubKey (hex to npub)", iterations, elapsed)
    }

    @Test
    fun `benchmark parsePubKey - invalid hex returns null`() {
        val invalid = "not-a-valid-hex-key!!!"
        val iterations = 200_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                parsePubKey(invalid)
            }
        }
        printResult("parsePubKey (invalid, returns null)", iterations, elapsed)
    }

    @Test
    fun `benchmark isRemembered - signPolicy 2 shortcircuit`() {
        val iterations = 500_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                isRemembered(signPolicy = 2, permission = null)
            }
        }
        printResult("isRemembered (signPolicy=2, null permission)", iterations, elapsed)
    }

    @Test
    fun `benchmark isRemembered - future acceptUntil`() {
        val permission = permissionWith(acceptable = true, acceptUntil = TimeUtils.now() + 3600)
        val iterations = 500_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                isRemembered(signPolicy = null, permission = permission)
            }
        }
        printResult("isRemembered (future acceptUntil, returns true)", iterations, elapsed)
    }

    @Test
    fun `benchmark isRemembered - future rejectUntil`() {
        val permission = permissionWith(acceptable = false, rejectUntil = TimeUtils.now() + 3600)
        val iterations = 500_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                isRemembered(signPolicy = null, permission = permission)
            }
        }
        printResult("isRemembered (future rejectUntil, returns false)", iterations, elapsed)
    }

    @Test
    fun `benchmark isRemembered - expired permission`() {
        val permission = permissionWith(acceptable = true, acceptUntil = TimeUtils.now() - 3600)
        val iterations = 500_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                isRemembered(signPolicy = null, permission = permission)
            }
        }
        printResult("isRemembered (expired, returns null)", iterations, elapsed)
    }

    @Test
    fun `benchmark isRemembered - null permission no policy`() {
        val iterations = 500_000
        val elapsed = measureNanoTime {
            repeat(iterations) {
                isRemembered(signPolicy = null, permission = null)
            }
        }
        printResult("isRemembered (null permission, null policy)", iterations, elapsed)
    }

    private fun printResult(label: String, iterations: Int, elapsedNs: Long) {
        val totalMs = elapsedNs / 1_000_000.0
        val nsPerOp = elapsedNs.toDouble() / iterations
        println("BENCHMARK [$label]: ${iterations.formatCount()} ops | ${totalMs.fmt(2)}ms total | ${nsPerOp.fmt(1)}ns/op")
    }

    private fun Int.formatCount(): String = when {
        this >= 1_000_000 ->
            "${this / 1_000_000}M"
        this >= 1_000 ->
            "${this / 1_000}k"
        else ->
            toString()
    }

    private fun Double.fmt(decimals: Int) = "%.${decimals}f".format(this)

    private fun permissionWith(
        acceptable: Boolean = true,
        acceptUntil: Long = 0L,
        rejectUntil: Long = 0L,
    ) = ApplicationPermissionsEntity(
        id = 1,
        pkKey = "testKey",
        type = "sign_event",
        kind = 1,
        acceptable = acceptable,
        rememberType = 1,
        acceptUntil = acceptUntil,
        rejectUntil = rejectUntil,
    )
}
