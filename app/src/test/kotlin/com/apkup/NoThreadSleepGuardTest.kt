package com.apkup

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static regression guard forbidding wall-clock `Thread` + `.sleep(` calls anywhere under
 * `app/src/test/kotlin/`. Tests must use `kotlinx.coroutines.test.runTest`, `ManualClock`,
 * `SyncGate`, `ConcurrencyBarrier`, `CountDownLatch`, or `CompletableDeferred` instead.
 */
class NoThreadSleepGuardTest {

    @Test
    fun `no unit test file under app src test kotlin calls Thread sleep`() {
        val userDir = File(System.getProperty("user.dir") ?: ".")
        val testRoot = sequenceOf(
            File(userDir, "src/test/kotlin"),
            File(userDir, "app/src/test/kotlin"),
            File(userDir.parentFile ?: userDir, "app/src/test/kotlin")
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/test/kotlin from user.dir=${userDir.absolutePath}")

        val forbiddenCall = "Thread." + "sleep("
        val violations = mutableListOf<String>()

        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "NoThreadSleepGuardTest.kt" }
            .sortedBy { it.invariantSeparatorsPath }
            .forEach { file ->
                var inBlockComment = false
                file.readLines().forEachIndexed { idx, rawLine ->
                    val stripped = stripComments(rawLine, inBlockComment).also {
                        inBlockComment = it.second
                    }.first
                    if (stripped.contains(forbiddenCall)) {
                        val rel = file.relativeTo(testRoot).invariantSeparatorsPath
                        violations += "$rel:${idx + 1}: ${rawLine.trim()}"
                    }
                }
            }

        assertTrue(
            "Found forbidden $forbiddenCall calls in JVM unit tests (use SyncGate, ConcurrencyBarrier, ManualClock, or runTest):\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    private fun stripComments(line: String, startInBlockComment: Boolean): Pair<String, Boolean> {
        val out = StringBuilder(line.length)
        var inBlock = startInBlockComment
        var inString = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            val next = line.getOrNull(i + 1)
            if (inBlock) {
                if (c == '*' && next == '/') {
                    inBlock = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (inString) {
                out.append(c)
                if (c == '\\' && next != null) {
                    out.append(next)
                    i += 2
                    continue
                }
                if (c == '"') {
                    inString = false
                }
                i++
                continue
            }
            if (c == '/' && next == '/') {
                break
            }
            if (c == '/' && next == '*') {
                inBlock = true
                i += 2
                continue
            }
            if (c == '"') {
                inString = true
            }
            out.append(c)
            i++
        }
        return out.toString() to inBlock
    }
}
