package com.apkup

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static regression guard forbidding wall-clock `Thread` + `.sleep(` calls and wall-clock
 * `delay(` calls inside `runBlocking` unit tests under `app/src/test/kotlin/`.
 *
 * Tests must use `kotlinx.coroutines.test.runTest` (virtual time), `ManualClock`, `SyncGate`,
 * `ConcurrencyBarrier`, `CountDownLatch`, `CompletableDeferred`, or `com.apkup.testutil.awaitCondition`.
 */
class NoThreadSleepGuardTest {

    private fun locateTestRoot(): File {
        val userDir = File(System.getProperty("user.dir") ?: ".")
        return sequenceOf(
            File(userDir, "src/test/kotlin"),
            File(userDir, "app/src/test/kotlin"),
            File(userDir.parentFile ?: userDir, "app/src/test/kotlin")
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/test/kotlin from user.dir=${userDir.absolutePath}")
    }

    @Test
    fun `no unit test file under app src test kotlin calls Thread sleep`() {
        val testRoot = locateTestRoot()
        val forbiddenCall = "Thread." + "sleep("
        val violations = mutableListOf<String>()

        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "NoThreadSleepGuardTest.kt" }
            .sortedBy { it.invariantSeparatorsPath }
            .forEach { file ->
                var inBlockComment = false
                file.readLines().forEachIndexed { idx, rawLine ->
                    val stripped = stripCommentsAndMaskStrings(rawLine, inBlockComment).also {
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

    @Test
    fun `no unit test file under app src test kotlin calls wall clock delay outside runTest`() {
        val testRoot = locateTestRoot()
        val delayCallRegex = Regex("""\bdelay\s*\(""")
        val funDeclRegex = Regex("""\bfun\s+""")
        val runTestHeaderRegex = Regex("""\brunTest\b""")
        val allowedHarnessFiles = setOf(
            "NoThreadSleepGuardTest.kt",
            "DeterminismHarness.kt"
        )
        val violations = mutableListOf<String>()

        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name !in allowedHarnessFiles }
            .sortedBy { it.invariantSeparatorsPath }
            .forEach { file ->
                var inBlockComment = false
                var braceDepth = 0
                var pendingFunHeader: StringBuilder? = null
                var pendingFunBaseDepth = -1
                var activeRunTestBodyDepth = -1

                file.readLines().forEachIndexed { idx, rawLine ->
                    val stripped = stripCommentsAndMaskStrings(rawLine, inBlockComment).also {
                        inBlockComment = it.second
                    }.first

                    if (activeRunTestBodyDepth < 0 && pendingFunHeader == null && braceDepth <= 1 && funDeclRegex.containsMatchIn(stripped)) {
                        pendingFunHeader = StringBuilder()
                        pendingFunBaseDepth = braceDepth
                    }

                    pendingFunHeader?.let { header ->
                        header.append(' ').append(stripped)
                        if (stripped.contains('{')) {
                            val headerBeforeBody = header.toString().substringBefore('{')
                            if (runTestHeaderRegex.containsMatchIn(headerBeforeBody)) {
                                activeRunTestBodyDepth = pendingFunBaseDepth + 1
                            }
                            pendingFunHeader = null
                        }
                    }

                    val isInsideVirtualTimeRunTest = activeRunTestBodyDepth >= 0
                    if (!isInsideVirtualTimeRunTest && delayCallRegex.containsMatchIn(stripped)) {
                        val rel = file.relativeTo(testRoot).invariantSeparatorsPath
                        violations += "$rel:${idx + 1}: ${rawLine.trim()}"
                    }

                    for (ch in stripped) {
                        if (ch == '{') braceDepth++
                        else if (ch == '}') braceDepth = (braceDepth - 1).coerceAtLeast(0)
                    }
                    if (activeRunTestBodyDepth >= 0 && braceDepth < activeRunTestBodyDepth) {
                        activeRunTestBodyDepth = -1
                    }
                }
            }

        assertTrue(
            "Found forbidden wall-clock delay(...) calls outside virtual-time runTest " +
                "(use runTest, SyncGate, ConcurrencyBarrier, CompletableDeferred, or testutil.awaitCondition):\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    private fun stripCommentsAndMaskStrings(line: String, startInBlockComment: Boolean): Pair<String, Boolean> {
        val out = StringBuilder(line.length)
        var inBlock = startInBlockComment
        var inString = false
        var inBacktickIdent = false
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
                if (c == '\\' && next != null) {
                    out.append("  ")
                    i += 2
                    continue
                }
                if (c == '"') {
                    inString = false
                    out.append('"')
                } else {
                    out.append(' ')
                }
                i++
                continue
            }
            if (inBacktickIdent) {
                if (c == '`') {
                    inBacktickIdent = false
                    out.append('`')
                } else {
                    out.append('_')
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
                out.append('"')
                i++
                continue
            }
            if (c == '`') {
                inBacktickIdent = true
                out.append('`')
                i++
                continue
            }
            out.append(c)
            i++
        }
        return out.toString() to inBlock
    }
}
