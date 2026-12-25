package com.greenart7c3.nostrsigner.service

import org.junit.Assert.assertEquals
import org.junit.Test

class CallerCertVerifierTest {
    private val certA = "aa".repeat(32)
    private val certB = "bb".repeat(32)
    private val certC = "cc".repeat(32)

    @Test
    fun `null stored pin returns NotPinned regardless of installed signers`() {
        assertEquals(CertVerificationResult.NotPinned, CallerCertVerifier.verifyPin(null, null))
        assertEquals(CertVerificationResult.NotPinned, CallerCertVerifier.verifyPin(null, InstalledSigners(setOf(certA))))
    }

    @Test
    fun `null or empty installed signers return Unverifiable when a row exists`() {
        assertEquals(CertVerificationResult.Unverifiable, CallerCertVerifier.verifyPin("", null))
        assertEquals(CertVerificationResult.Unverifiable, CallerCertVerifier.verifyPin(certA, null))
        assertEquals(CertVerificationResult.Unverifiable, CallerCertVerifier.verifyPin(certA, InstalledSigners(emptySet())))
    }

    @Test
    fun `empty stored pin returns Unpinned with canonical pin for TOFU`() {
        val single = InstalledSigners(setOf(certA))
        assertEquals(CertVerificationResult.Unpinned(certA), CallerCertVerifier.verifyPin("", single))

        val multi = InstalledSigners(setOf(certB, certA), hasMultipleSigners = true)
        assertEquals(CertVerificationResult.Unpinned("$certA,$certB"), CallerCertVerifier.verifyPin("", multi))
    }

    @Test
    fun `single and multi-signer exact sets match regardless of set iteration order`() {
        assertEquals(CertVerificationResult.Match, CallerCertVerifier.verifyPin(certA, InstalledSigners(setOf(certA))))

        val multi = InstalledSigners(linkedSetOf(certB, certA), hasMultipleSigners = true)
        assertEquals("$certA,$certB", multi.canonicalPin)
        assertEquals(CertVerificationResult.Match, CallerCertVerifier.verifyPin("$certA,$certB", multi))
    }

    @Test
    fun `single-signer v3 key rotation returns Rotated when old pin is in history`() {
        val rotated = InstalledSigners(
            currentSigners = setOf(certB),
            historySigners = setOf(certA, certB),
            hasMultipleSigners = false,
        )
        assertEquals(CertVerificationResult.Rotated(certB), CallerCertVerifier.verifyPin(certA, rotated))
    }

    @Test
    fun `multi-signer changes and unrelated single-signer changes return Mismatch`() {
        assertEquals(
            CertVerificationResult.Mismatch,
            CallerCertVerifier.verifyPin(certA, InstalledSigners(setOf(certB), historySigners = setOf(certB))),
        )
        assertEquals(
            CertVerificationResult.Mismatch,
            CallerCertVerifier.verifyPin(certA, InstalledSigners(setOf(certA, certB), historySigners = setOf(certA), hasMultipleSigners = true)),
        )
        assertEquals(
            CertVerificationResult.Mismatch,
            CallerCertVerifier.verifyPin("$certA,$certB", InstalledSigners(setOf(certA), historySigners = setOf(certA), hasMultipleSigners = false)),
        )
        assertEquals(
            CertVerificationResult.Mismatch,
            CallerCertVerifier.verifyPin("$certA,$certB", InstalledSigners(setOf(certA, certC), hasMultipleSigners = true)),
        )
    }

    @Test
    fun `sha256Hex produces lowercase 64-char hex digest`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            CallerCertVerifier.sha256Hex(ByteArray(0)),
        )
    }
}
