package com.apkup

import android.content.pm.PackageInfo
import com.apkup.util.buildUninstallIntent
import com.apkup.util.getSignature
import com.apkup.util.getSignatureSha1
import com.apkup.util.getSignatureSha256
import com.apkup.util.launchWithMutex
import com.apkup.util.selectActiveCertificateBytes
import com.apkup.util.toSha1
import com.apkup.util.toSha256
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ExtensionsSignatureAndHelpersTest {

    @Test
    fun `toSha1 toSha256 and empty PackageInfo getSignature helpers compute expected digests`() {
        val abc = "abc".toByteArray(Charsets.UTF_8)
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", abc.toSha1())
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            abc.toSha256()
        )

        val emptyPkgInfo = PackageInfo()
        assertEquals(0, emptyPkgInfo.getSignature().size)
        assertEquals("", emptyPkgInfo.getSignatureSha1())
        assertEquals("", emptyPkgInfo.getSignatureSha256())
    }

    @Test
    fun `selectActiveCertificateBytes handles single signer deterministic multi-signer sorting rotation history and legacy fallback`() {
        val certA = "CERT_ALPHA".toByteArray()
        val certB = "CERT_BRAVO".toByteArray()
        val certC = "CERT_CHARLIE".toByteArray()

        // 1. Single active signer
        assertArrayEquals(
            certA,
            selectActiveCertificateBytes(
                hasSigningInfo = true,
                hasMultipleSigners = false,
                apkContentsSigners = listOf(certA, certB)
            )
        )

        // 2. Multi-signer concatenation is sorted by SHA-256 regardless of input order
        val multiOrder1 = selectActiveCertificateBytes(
            hasSigningInfo = true,
            hasMultipleSigners = true,
            apkContentsSigners = listOf(certA, certB, certC)
        )
        val multiOrder2 = selectActiveCertificateBytes(
            hasSigningInfo = true,
            hasMultipleSigners = true,
            apkContentsSigners = listOf(certC, certA, certB)
        )
        assertArrayEquals("Multi-signer byte concatenation must be order-independent", multiOrder1, multiOrder2)
        assertEquals(certA.size + certB.size + certC.size, multiOrder1.size)

        // Multi-signer with 1 or 0 signers
        assertArrayEquals(
            certB,
            selectActiveCertificateBytes(
                hasSigningInfo = true,
                hasMultipleSigners = true,
                apkContentsSigners = listOf(certB)
            )
        )
        assertEquals(
            0,
            selectActiveCertificateBytes(
                hasSigningInfo = true,
                hasMultipleSigners = true,
                apkContentsSigners = emptyList()
            ).size
        )

        // 3. Key rotation fallback to last entry in signingCertificateHistory when apkContentsSigners is null/empty
        assertArrayEquals(
            certC,
            selectActiveCertificateBytes(
                hasSigningInfo = true,
                hasMultipleSigners = false,
                apkContentsSigners = emptyList(),
                signingCertificateHistory = listOf(certA, certC)
            )
        )
        assertEquals(
            0,
            selectActiveCertificateBytes(
                hasSigningInfo = true,
                hasMultipleSigners = false,
                apkContentsSigners = null,
                signingCertificateHistory = emptyList()
            ).size
        )

        // 4. Legacy signatures fallback when signingInfo == null
        assertArrayEquals(
            certB,
            selectActiveCertificateBytes(
                hasSigningInfo = false,
                legacySignatures = listOf(certB, certA)
            )
        )
        assertEquals(
            0,
            selectActiveCertificateBytes(
                hasSigningInfo = false,
                legacySignatures = null
            ).size
        )
    }

    @Test
    fun `launchWithMutex enforces strict serialization unlocks after exception and forwards CoroutineContext`() = runTest {
        val mutex = Mutex()
        val activeInsideLock = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val order = CopyOnWriteArrayList<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()

        val job1 = launchWithMutex(mutex, context = CoroutineName("mutex-worker-1")) {
            val cur = activeInsideLock.incrementAndGet()
            maxConcurrent.accumulateAndGet(cur, ::maxOf)
            try {
                assertEquals("mutex-worker-1", coroutineContext[CoroutineName]?.name)
                order += "enter-1"
                firstEntered.complete(Unit)
                releaseFirst.await()
                order += "exit-1"
            } finally {
                activeInsideLock.decrementAndGet()
            }
        }

        firstEntered.await()

        // Launch a throwing job under SupervisorJob so it fails inside the mutex without cancelling testScope
        val supScope = this + SupervisorJob() + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }
        val job2 = supScope.launchWithMutex(mutex) {
            val cur = activeInsideLock.incrementAndGet()
            maxConcurrent.accumulateAndGet(cur, ::maxOf)
            try {
                order += "enter-2-throw"
                throw IllegalStateException("Simulated failure inside launchWithMutex")
            } finally {
                activeInsideLock.decrementAndGet()
            }
        }

        val job3 = launchWithMutex(mutex) {
            val cur = activeInsideLock.incrementAndGet()
            maxConcurrent.accumulateAndGet(cur, ::maxOf)
            try {
                order += "enter-3"
            } finally {
                activeInsideLock.decrementAndGet()
            }
        }

        releaseFirst.complete(Unit)
        job1.join()
        job2.join()
        job3.join()

        assertEquals(1, maxConcurrent.get())
        assertEquals(listOf("enter-1", "exit-1", "enter-2-throw", "enter-3"), order.toList())
    }

    @Test
    fun `buildUninstallIntent rejects invalid package names and builds non-null intent for valid package names`() {
        assertNull(buildUninstallIntent(""))
        assertNull(buildUninstallIntent("   "))
        assertNull(buildUninstallIntent("invalid package!"))
        assertNull(buildUninstallIntent("../com.example.escape"))
        assertNull(buildUninstallIntent("singleword"))

        assertNotNull(buildUninstallIntent("org.mozilla.firefox", newTask = true))
        assertNotNull(buildUninstallIntent("com.apkup.test_app", newTask = false))
    }
}
