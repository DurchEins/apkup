package com.apkup

import com.apkup.repository.KnownRepoEntry
import com.apkup.repository.RepoHostValidator
import com.apkup.util.ApkIntegrityVerifier
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class KnownReposAssetTest {

    @Test
    fun `known_repos json has at least 150 valid unique curated entries`() {
        val assetFile = listOf(
            File("src/main/assets/repos/known_repos.json"),
            File("app/src/main/assets/repos/known_repos.json")
        ).firstOrNull { it.isFile }
            ?: error("Could not locate src/main/assets/repos/known_repos.json from ${File(".").absolutePath}")

        val typeToken = object : TypeToken<List<KnownRepoEntry>>() {}.type
        val entries: List<KnownRepoEntry> = Gson().fromJson(assetFile.readText(Charsets.UTF_8), typeToken)

        assertTrue("Expected >= 150 entries in known_repos.json, got ${entries.size}", entries.size >= 150)

        val seenPackages = HashSet<String>(entries.size)
        val allowedTypes = setOf("github", "gitlab", "codeberg")

        for (entry in entries) {
            val pkg = entry.`package`.trim()
            assertTrue("Invalid Android package name: '$pkg'", ApkIntegrityVerifier.isValidPackageName(pkg))
            assertTrue("Duplicate package entry: '$pkg'", seenPackages.add(pkg))

            val ftype = entry.type.trim().lowercase(Locale.ROOT)
            assertTrue("Unsupported repo type '$ftype' for $pkg", ftype in allowedTypes)

            val parts = entry.repo.trim().trim('/').split('/').filter { it.isNotBlank() }
            assertTrue(
                "Invalid repo slug '${entry.repo}' for $pkg",
                RepoHostValidator.isValidRepoSlugSegments(parts)
            )
            if (ftype == "github" || ftype == "codeberg") {
                assertTrue("Expected owner/repo arity for $pkg (${entry.repo})", parts.size == 2)
            } else {
                assertTrue("Expected group/repo arity >= 2 for GitLab $pkg (${entry.repo})", parts.size >= 2)
            }

            entry.host?.let { customHost ->
                assertTrue(
                    "Disallowed custom host '$customHost' for $pkg",
                    RepoHostValidator.isAllowedRepoHost(customHost, allowLanHosts = false)
                )
            }

            entry.assetFilterRegex?.let { pattern ->
                assertFalse("Blank assetFilterRegex for $pkg", pattern.isBlank())
                Regex(pattern)
            }
        }

        // Baseline & flagship entries must remain intact
        val pkgSet = seenPackages
        for (required in listOf(
            "com.apkup",
            "org.schabi.newpipe",
            "dev.imranr.obtainium",
            "org.fdroid.fdroid",
            "org.thoughtcrime.securesms"
        )) {
            assertTrue("Missing baseline entry '$required'", required in pkgSet)
        }
    }
}
