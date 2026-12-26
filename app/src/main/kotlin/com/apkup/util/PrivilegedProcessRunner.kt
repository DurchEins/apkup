package com.apkup.util

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.DEFAULT_BUFFER_SIZE

/**
 * Lightweight abstraction over a privileged child process (`java.lang.Process` for Root `su`
 * or `IRemoteProcess` for Shizuku) so both share identical async stdin streaming, bounded
 * stdout/stderr draining, and total wall-clock timeout enforcement.
 */
internal interface PrivilegedProcessHandle {
    val stdin: OutputStream?
    val stdout: InputStream?
    val stderr: InputStream?
    fun waitForExit(): Int
    fun destroyForcibly()

    companion object {
        fun fromProcess(
            process: Process,
            includeStderr: Boolean = false
        ): PrivilegedProcessHandle {
            val stdinStream = runCatching { process.outputStream }.getOrNull()
            val stdoutStream = runCatching { process.inputStream }.getOrNull()
            val stderrStream = if (includeStderr) runCatching { process.errorStream }.getOrNull() else null
            return object : PrivilegedProcessHandle {
                override val stdin: OutputStream? = stdinStream
                override val stdout: InputStream? = stdoutStream
                override val stderr: InputStream? = stderrStream
                override fun waitForExit(): Int = process.waitFor()
                override fun destroyForcibly() {
                    process.destroyForcibly()
                }
            }
        }
    }
}

internal data class PrivilegedProcessResult(
    val exitCode: Int?,
    val timedOut: Boolean,
    val stdout: String,
    val stderr: String,
    val pipeError: Throwable? = null,
    val waitError: Throwable? = null
)

/**
 * Shared runner for privileged `pm` / `su` / Shizuku subprocesses.
 *
 * Guarantees:
 * - Total timeout starts immediately before any stdin streaming begins.
 * - `stdin` is written on a dedicated daemon thread so a stalled child process cannot block the caller
 *   or hold installer locks (`installMutex` / `rootInstallLock`) indefinitely.
 * - Write errors such as `Broken pipe` are captured in [PrivilegedProcessResult.pipeError] rather than
 *   aborting before `stdout`/`stderr` are drained and the child exit code is observed.
 * - On timeout, the child is forcibly destroyed, `stdin` is closed and the writer thread interrupted,
 *   and all thread joins are strictly bounded.
 */
internal object PrivilegedProcessRunner {
    private const val NORMAL_JOIN_TIMEOUT_MS = 2_000L
    private const val STDIN_FINISH_GRACE_MS = 500L
    private const val TIMEOUT_JOIN_MS = 1_000L
    private const val TIMEOUT_AUX_JOIN_MS = 500L

    fun run(
        handle: PrivilegedProcessHandle,
        input: InputStream? = null,
        timeoutMs: Long,
        maxStdoutChars: Int,
        maxStderrChars: Int = maxStdoutChars,
        stdoutLineFilter: ((String) -> Boolean)? = null,
        threadPrefix: String = "privileged-proc"
    ): PrivilegedProcessResult {
        val effectiveTimeoutMs = timeoutMs.coerceAtLeast(1L)
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(effectiveTimeoutMs)

        val stdoutBuffer = StringBuffer()
        val stderrBuffer = StringBuffer()

        val stdoutThread = handle.stdout?.let { stream ->
            startDrainThread(
                stream = stream,
                sink = stdoutBuffer,
                maxChars = maxStdoutChars,
                lineFilter = stdoutLineFilter,
                threadName = "$threadPrefix-stdout"
            )
        }
        val stderrThread = handle.stderr?.let { stream ->
            startDrainThread(
                stream = stream,
                sink = stderrBuffer,
                maxChars = maxStderrChars,
                lineFilter = null,
                threadName = "$threadPrefix-stderr"
            )
        }

        val pipeError = AtomicReference<Throwable?>(null)
        val stdinThread = if (input != null) {
            Thread({
                try {
                    val procOut = handle.stdin
                        ?: throw IOException("Process stdin stream is unavailable")
                    procOut.use { out ->
                        input.copyTo(out, DEFAULT_BUFFER_SIZE)
                        out.flush()
                    }
                } catch (t: Throwable) {
                    pipeError.compareAndSet(null, t)
                }
            }, "$threadPrefix-stdin").apply {
                isDaemon = true
                start()
            }
        } else {
            runCatching { handle.stdin?.close() }
            null
        }

        val exitCodeHolder = AtomicInteger(Int.MIN_VALUE)
        val waitError = AtomicReference<Throwable?>(null)
        val exitLatch = CountDownLatch(1)
        val waitThread = Thread({
            try {
                exitCodeHolder.set(handle.waitForExit())
            } catch (t: Throwable) {
                waitError.set(t)
            } finally {
                exitLatch.countDown()
            }
        }, "$threadPrefix-wait").apply {
            isDaemon = true
            start()
        }

        val remainingNanos = (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)
        val finished = try {
            exitLatch.await(remainingNanos, TimeUnit.NANOSECONDS)
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

        if (!finished) {
            runCatching { handle.destroyForcibly() }
            runCatching { handle.stdin?.close() }
            stdinThread?.interrupt()
            runCatching { handle.stdout?.close() }
            runCatching { handle.stderr?.close() }
            stdoutThread?.interrupt()
            stderrThread?.interrupt()

            joinBounded(stdinThread, TIMEOUT_AUX_JOIN_MS)
            joinBounded(stdoutThread, TIMEOUT_JOIN_MS)
            joinBounded(stderrThread, TIMEOUT_AUX_JOIN_MS)
            joinBounded(waitThread, TIMEOUT_AUX_JOIN_MS)

            return PrivilegedProcessResult(
                exitCode = null,
                timedOut = true,
                stdout = stdoutBuffer.toString(),
                stderr = stderrBuffer.toString(),
                pipeError = pipeError.get(),
                waitError = waitError.get()
            )
        }

        if (stdinThread != null) {
            joinBounded(stdinThread, STDIN_FINISH_GRACE_MS)
            if (stdinThread.isAlive) {
                runCatching { handle.stdin?.close() }
                stdinThread.interrupt()
                joinBounded(stdinThread, TIMEOUT_AUX_JOIN_MS)
            }
        }
        joinBounded(stdoutThread, NORMAL_JOIN_TIMEOUT_MS)
        joinBounded(stderrThread, NORMAL_JOIN_TIMEOUT_MS)

        val code = exitCodeHolder.get()
        return PrivilegedProcessResult(
            exitCode = if (code == Int.MIN_VALUE) null else code,
            timedOut = false,
            stdout = stdoutBuffer.toString(),
            stderr = stderrBuffer.toString(),
            pipeError = pipeError.get(),
            waitError = waitError.get()
        )
    }

    private fun startDrainThread(
        stream: InputStream,
        sink: StringBuffer,
        maxChars: Int,
        lineFilter: ((String) -> Boolean)?,
        threadName: String
    ): Thread = Thread({
        runCatching {
            if (maxChars <= 0) {
                stream.use { input ->
                    val discard = ByteArray(2048)
                    while (input.read(discard) >= 0) {
                        // Drain without unbounded allocation
                    }
                }
            } else {
                stream.bufferedReader().use { reader ->
                    if (lineFilter != null) {
                        var line = reader.readLine()
                        while (line != null) {
                            if (lineFilter(line) && sink.length < maxChars) {
                                val remaining = maxChars - sink.length
                                val trimmed = if (line.length <= remaining) line else line.substring(0, remaining)
                                sink.append(trimmed)
                                if (sink.length < maxChars) {
                                    sink.append('\n')
                                }
                            }
                            line = reader.readLine()
                        }
                    } else {
                        val chunk = CharArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val read = reader.read(chunk)
                            if (read < 0) break
                            if (sink.length < maxChars) {
                                val remaining = maxChars - sink.length
                                sink.append(chunk, 0, minOf(read, remaining))
                            }
                        }
                    }
                }
            }
        }
    }, threadName).apply {
        isDaemon = true
        start()
    }

    private fun joinBounded(thread: Thread?, timeoutMs: Long) {
        if (thread == null || !thread.isAlive) return
        try {
            thread.join(timeoutMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
