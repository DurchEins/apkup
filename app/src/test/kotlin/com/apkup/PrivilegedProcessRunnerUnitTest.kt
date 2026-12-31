package com.apkup

import com.apkup.util.PrivilegedProcessHandle
import com.apkup.util.PrivilegedProcessRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class PrivilegedProcessRunnerUnitTest {

    @Test
    fun `discard mode when maxChars is zero or negative drains streams completely without retaining output`() {
        val stdoutBytes = ByteArray(9_000) { (it % 26 + 'a'.code).toByte() }
        val stderrBytes = ByteArray(7_500) { (it % 26 + 'A'.code).toByte() }
        val stdoutReadCount = AtomicInteger(0)
        val stderrReadCount = AtomicInteger(0)
        val stdoutClosed = AtomicBoolean(false)
        val stderrClosed = AtomicBoolean(false)

        val handle = object : PrivilegedProcessHandle {
            override val stdin: OutputStream? = null
            override val stdout: InputStream = trackingInputStream(stdoutBytes, stdoutReadCount, stdoutClosed)
            override val stderr: InputStream = trackingInputStream(stderrBytes, stderrReadCount, stderrClosed)
            override fun waitForExit(): Int = 0
            override fun destroyForcibly() = Unit
        }

        val result = PrivilegedProcessRunner.run(
            handle = handle,
            input = null,
            timeoutMs = 5_000L,
            maxStdoutChars = 0,
            maxStderrChars = -1
        )

        assertFalse(result.timedOut)
        assertEquals(0, result.exitCode)
        assertEquals("", result.stdout)
        assertEquals("", result.stderr)
        assertEquals(stdoutBytes.size, stdoutReadCount.get())
        assertEquals(stderrBytes.size, stderrReadCount.get())
        assertTrue(stdoutClosed.get())
        assertTrue(stderrClosed.get())
    }

    @Test
    fun `stdoutLineFilter keeps only matching lines, caps at maxStdoutChars, and omits trailing newline at exact boundary`() {
        val lines = listOf(
            "noise: ignored line 1",
            "KEEP:alpha",
            "noise: ignored line 2",
            "KEEP:beta",
            "KEEP:gamma-overflow"
        ).joinToString("\n")

        // Case 1: exact boundary match ("KEEP:alpha" is 10 chars -> maxStdoutChars = 10 -> no trailing '\n')
        val exactBoundary = PrivilegedProcessRunner.run(
            handle = stringHandle(exitCode = 0, stdout = lines),
            timeoutMs = 5_000L,
            maxStdoutChars = 10,
            stdoutLineFilter = { it.startsWith("KEEP:") }
        )
        assertEquals("KEEP:alpha", exactBoundary.stdout)
        assertEquals(10, exactBoundary.stdout.length)

        // Case 2: multi-line filter + truncation in middle of third matching line
        // "KEEP:alpha\n" (11) + "KEEP:beta\n" (10) = 21 chars; maxStdoutChars = 27 leaves 6 chars ("KEEP:g")
        val truncated = PrivilegedProcessRunner.run(
            handle = stringHandle(exitCode = 0, stdout = lines),
            timeoutMs = 5_000L,
            maxStdoutChars = 27,
            stdoutLineFilter = { it.startsWith("KEEP:") }
        )
        assertEquals("KEEP:alpha\nKEEP:beta\nKEEP:g", truncated.stdout)
        assertEquals(27, truncated.stdout.length)
    }

    @Test
    fun `non-null input with unavailable handle stdin records IOException in pipeError while draining output`() {
        val handle = object : PrivilegedProcessHandle {
            override val stdin: OutputStream? = null
            override val stdout: InputStream = ByteArrayInputStream("ok-out".toByteArray())
            override val stderr: InputStream = ByteArrayInputStream("ok-err".toByteArray())
            override fun waitForExit(): Int = 7
            override fun destroyForcibly() = Unit
        }

        val result = PrivilegedProcessRunner.run(
            handle = handle,
            input = ByteArrayInputStream("payload".toByteArray()),
            timeoutMs = 5_000L,
            maxStdoutChars = 256
        )

        assertFalse(result.timedOut)
        assertEquals(7, result.exitCode)
        assertEquals("ok-out", result.stdout)
        assertEquals("ok-err", result.stderr)
        assertTrue(result.pipeError is IOException)
        assertNull(result.waitError)
    }

    @Test
    fun `null input closes child stdin stream immediately`() {
        val stdinClosed = AtomicBoolean(false)
        val trackingStdin = object : ByteArrayOutputStream() {
            override fun close() {
                stdinClosed.set(true)
                super.close()
            }
        }
        val handle = object : PrivilegedProcessHandle {
            override val stdin: OutputStream = trackingStdin
            override val stdout: InputStream = ByteArrayInputStream("done".toByteArray())
            override val stderr: InputStream? = null
            override fun waitForExit(): Int = 0
            override fun destroyForcibly() = Unit
        }

        val result = PrivilegedProcessRunner.run(
            handle = handle,
            input = null,
            timeoutMs = 5_000L,
            maxStdoutChars = 64
        )

        assertEquals(0, result.exitCode)
        assertEquals("done", result.stdout)
        assertTrue("Child stdin must be closed when input == null", stdinClosed.get())
    }

    @Test
    fun `exception in waitForExit populates waitError and leaves exitCode null`() {
        val boom = IllegalStateException("binder died during waitForExit")
        val handle = object : PrivilegedProcessHandle {
            override val stdin: OutputStream? = null
            override val stdout: InputStream = ByteArrayInputStream("partial-out".toByteArray())
            override val stderr: InputStream = ByteArrayInputStream("partial-err".toByteArray())
            override fun waitForExit(): Int = throw boom
            override fun destroyForcibly() = Unit
        }

        val result = PrivilegedProcessRunner.run(
            handle = handle,
            input = null,
            timeoutMs = 5_000L,
            maxStdoutChars = 256
        )

        assertFalse(result.timedOut)
        assertNull(result.exitCode)
        assertSame(boom, result.waitError)
        assertEquals("partial-out", result.stdout)
        assertEquals("partial-err", result.stderr)
    }

    @Test
    fun `zero or negative timeoutMs clamps to 1ms, destroys stalled process forcibly, and closes streams`() {
        val releaseExit = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)
        val stdinClosed = AtomicBoolean(false)
        val stdoutClosed = AtomicBoolean(false)
        val stderrClosed = AtomicBoolean(false)

        val blockingStream = { closedFlag: AtomicBoolean ->
            object : InputStream() {
                override fun read(): Int {
                    releaseExit.await(5, TimeUnit.SECONDS)
                    return -1
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    releaseExit.await(5, TimeUnit.SECONDS)
                    return -1
                }

                override fun close() {
                    closedFlag.set(true)
                    releaseExit.countDown()
                }
            }
        }

        val handle = object : PrivilegedProcessHandle {
            override val stdin: OutputStream = object : OutputStream() {
                override fun write(b: Int) {
                    releaseExit.await(5, TimeUnit.SECONDS)
                }

                override fun close() {
                    stdinClosed.set(true)
                }
            }
            override val stdout: InputStream = blockingStream(stdoutClosed)
            override val stderr: InputStream = blockingStream(stderrClosed)
            override fun waitForExit(): Int {
                releaseExit.await(5, TimeUnit.SECONDS)
                return 143
            }

            override fun destroyForcibly() {
                destroyed.set(true)
                releaseExit.countDown()
            }
        }

        val result = PrivilegedProcessRunner.run(
            handle = handle,
            input = ByteArrayInputStream(ByteArray(32) { 1 }),
            timeoutMs = 0L,
            maxStdoutChars = 128
        )

        assertTrue(result.timedOut)
        assertNull(result.exitCode)
        assertTrue(destroyed.get())
        assertTrue(stdinClosed.get())
        assertTrue(stdoutClosed.get())
        assertTrue(stderrClosed.get())
    }

    @Test
    fun `PrivilegedProcessHandle fromProcess honors includeStderr toggle and forwards waitFor and destroyForcibly`() {
        val destroyedCount = AtomicInteger(0)
        val fakeOut = ByteArrayOutputStream()
        val fakeIn = ByteArrayInputStream("stdout-bytes".toByteArray())
        val fakeErr = ByteArrayInputStream("stderr-bytes".toByteArray())

        fun newFakeProcess() = object : Process() {
            override fun getOutputStream(): OutputStream = fakeOut
            override fun getInputStream(): InputStream = fakeIn
            override fun getErrorStream(): InputStream = fakeErr
            override fun waitFor(): Int = 42
            override fun exitValue(): Int = 42
            override fun destroy() {
                destroyedCount.incrementAndGet()
            }

            override fun destroyForcibly(): Process {
                destroyedCount.incrementAndGet()
                return this
            }
        }

        val withoutStderr = PrivilegedProcessHandle.fromProcess(newFakeProcess(), includeStderr = false)
        assertSame(fakeOut, withoutStderr.stdin)
        assertSame(fakeIn, withoutStderr.stdout)
        assertNull(withoutStderr.stderr)
        assertEquals(42, withoutStderr.waitForExit())
        withoutStderr.destroyForcibly()
        assertEquals(1, destroyedCount.get())

        val withStderr = PrivilegedProcessHandle.fromProcess(newFakeProcess(), includeStderr = true)
        assertNotNull(withStderr.stderr)
        assertSame(fakeErr, withStderr.stderr)
        assertEquals(42, withStderr.waitForExit())
        withStderr.destroyForcibly()
        assertEquals(2, destroyedCount.get())
    }

    private fun stringHandle(
        exitCode: Int,
        stdout: String = "",
        stderr: String = ""
    ): PrivilegedProcessHandle = object : PrivilegedProcessHandle {
        override val stdin: OutputStream = ByteArrayOutputStream()
        override val stdout: InputStream = ByteArrayInputStream(stdout.toByteArray())
        override val stderr: InputStream = ByteArrayInputStream(stderr.toByteArray())
        override fun waitForExit(): Int = exitCode
        override fun destroyForcibly() = Unit
    }

    private fun trackingInputStream(
        data: ByteArray,
        bytesRead: AtomicInteger,
        closed: AtomicBoolean
    ): InputStream = object : InputStream() {
        private var pos = 0

        override fun read(): Int {
            if (pos >= data.size) return -1
            bytesRead.incrementAndGet()
            return data[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= data.size) return -1
            val count = minOf(len, data.size - pos)
            System.arraycopy(data, pos, b, off, count)
            pos += count
            bytesRead.addAndGet(count)
            return count
        }

        override fun close() {
            closed.set(true)
        }
    }
}
