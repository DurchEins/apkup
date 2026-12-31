package com.apkup.data.deeplink

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.obtainium.ObtainiumManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class DeepLinkParserTest {

    private val validFp = FDroidRepoConfig.IZZY_FINGERPRINT
    private val customFp = "A".repeat(64)

    @Test
    fun `fdroidrepo and fdroidrepos schemes parse valid HTTPS repos with and without fingerprint`() {
        val izzy = DeepLinkParser.parse(
            "fdroidrepo://apt.izzysoft.de/fdroid/repo?fingerprint=$validFp"
        ) as DeepLinkAction.AddFDroidRepo
        assertEquals("fdroidrepo", izzy.rawScheme)
        assertEquals("https://apt.izzysoft.de/fdroid/repo", izzy.config.normalizedUrl)
        assertEquals(validFp, izzy.config.normalizedFingerprint)

        val customSecure = DeepLinkParser.parse(
            "fdroidrepos://repo.example.org/fdroid/repo?fingerprint=$customFp&name=Example%20Repo"
        ) as DeepLinkAction.AddFDroidRepo
        assertEquals("fdroidrepos", customSecure.rawScheme)
        assertEquals("https://repo.example.org/fdroid/repo", customSecure.config.normalizedUrl)
        assertEquals(customFp, customSecure.config.normalizedFingerprint)
        assertEquals("Example Repo", customSecure.config.name)

        // TOFU-capable custom repo without fingerprint
        val tofuRepo = DeepLinkParser.parse(
            "fdroidrepos://custom.example.net/repo"
        ) as DeepLinkAction.AddFDroidRepo
        assertEquals("https://custom.example.net/repo", tofuRepo.config.normalizedUrl)
        assertEquals("", tofuRepo.config.normalizedFingerprint)

        // FDroidRepoConfig helper parity for fdroidrepos://
        assertEquals(
            "https://repo.example.org/fdroid/repo",
            FDroidRepoConfig.normalizeRepoBaseUrl("fdroidrepos://repo.example.org/fdroid/repo/")
        )
        assertTrue(
            FDroidRepoConfig.parseShareInput("fdroidrepos://repo.example.org/fdroid/repo").isSuccess
        )
    }

    @Test
    fun `https app link open repo parses valid URL, fingerprint, and display name`() {
        val encodedUrl = URLEncoder.encode("https://repo.example.org/fdroid/repo", "UTF-8")
        val link = "https://durcheins.github.io/apkup/open/repo?url=$encodedUrl&fingerprint=$customFp&name=My+Repo"
        val result = DeepLinkParser.parse(link) as DeepLinkAction.AddFDroidRepo
        assertEquals("https", result.rawScheme)
        assertEquals("https://repo.example.org/fdroid/repo", result.config.normalizedUrl)
        assertEquals(customFp, result.config.normalizedFingerprint)
        assertEquals("My Repo", result.config.name)
    }

    @Test
    fun `obtainium app and apps schemes and https open obtainium parse valid Obtainium and ObtainX JSON`() {
        val singleAppJson = """{"id":"org.schabi.newpipe","url":"https://github.com/TeamNewPipe/NewPipe","name":"NewPipe"}"""
        val encodedSingle = URLEncoder.encode(singleAppJson, "UTF-8").replace("+", "%20")
        val singleAction = DeepLinkParser.parse("obtainium://app/$encodedSingle") as DeepLinkAction.ImportObtainium
        val singlePreview = ObtainiumManager.buildImportPreview(singleAction.rawJson, emptySet())
        assertEquals(1, singlePreview.uninstalledCandidateApps.size)
        assertEquals("org.schabi.newpipe", singlePreview.uninstalledCandidateApps.first().packageName)

        val arrayJson = """[{"id":"org.fdroid.fdroid","url":"https://gitlab.com/fdroid/fdroidclient","name":"F-Droid"}]"""
        val encodedArray = URLEncoder.encode(arrayJson, "UTF-8").replace("+", "%20")
        val arrayAction = DeepLinkParser.parse("obtainium://apps/$encodedArray") as DeepLinkAction.ImportObtainium
        assertEquals(arrayJson, arrayAction.rawJson)

        val obtainXJson = """{"schemaVersion":2,"apps":[{"id":"dev.bikram.obtainx","url":"https://github.com/bikram-agarwal/ObtainX","name":"ObtainX"}],"settingsObtainX":{"theme":"dark"}}"""
        val encodedObtainX = URLEncoder.encode(obtainXJson, "UTF-8")
        val appLinkAction = DeepLinkParser.parse(
            "https://durcheins.github.io/apkup/open/obtainium?data=$encodedObtainX"
        ) as DeepLinkAction.ImportObtainium
        val obtainXPreview = ObtainiumManager.buildImportPreview(appLinkAction.rawJson, setOf("dev.bikram.obtainx"))
        assertEquals(1, obtainXPreview.matchedInstalledBindings.size)
        assertTrue(obtainXPreview.matchedInstalledBindings.containsKey("dev.bikram.obtainx"))

        // Obtainium query variants: extra parameters, case-insensitive DATA, with/without leading slash
        val queryWithExtraParam = DeepLinkParser.parse(
            "obtainium://app/?foo=1&data=$encodedSingle"
        ) as DeepLinkAction.ImportObtainium
        assertEquals("[$singleAppJson]", queryWithExtraParam.rawJson)

        val queryUppercaseData = DeepLinkParser.parse(
            "obtainium://app/?DATA=$encodedSingle"
        ) as DeepLinkAction.ImportObtainium
        assertEquals("[$singleAppJson]", queryUppercaseData.rawJson)

        val queryNoSlashMixedCase = DeepLinkParser.parse(
            "obtainium://app?foo=1&DaTa=$encodedSingle#section"
        ) as DeepLinkAction.ImportObtainium
        assertEquals("[$singleAppJson]", queryNoSlashMixedCase.rawJson)

        val appsQueryExtraParam = DeepLinkParser.parse(
            "obtainium://apps/?foo=1&DATA=$encodedArray"
        ) as DeepLinkAction.ImportObtainium
        assertEquals(arrayJson, appsQueryExtraParam.rawJson)

        val httpsUppercaseData = DeepLinkParser.parse(
            "https://durcheins.github.io/apkup/open/obtainium?foo=1&DATA=$encodedObtainX"
        ) as DeepLinkAction.ImportObtainium
        assertEquals(obtainXJson, httpsUppercaseData.rawJson)

        // Obtainium path variants with fragments (non-empty and empty)
        val pathWithFragment = DeepLinkParser.parse(
            "obtainium://app/$encodedSingle#section"
        ) as DeepLinkAction.ImportObtainium
        assertEquals("[$singleAppJson]", pathWithFragment.rawJson)

        val pathWithEmptyFragment = DeepLinkParser.parse(
            "obtainium://app/$encodedSingle#"
        ) as DeepLinkAction.ImportObtainium
        assertEquals("[$singleAppJson]", pathWithEmptyFragment.rawJson)

        val appsPathWithFragment = DeepLinkParser.parse(
            "obtainium://apps/$encodedArray#top"
        ) as DeepLinkAction.ImportObtainium
        assertEquals(arrayJson, appsPathWithFragment.rawJson)

        // Missing data parameter or broken payload still returns INVALID_JSON
        val missingData = DeepLinkParser.parse("obtainium://app/?foo=1")
        assertEquals(DeepLinkRejectReason.INVALID_JSON, (missingData as DeepLinkAction.Invalid).reason)

        val brokenFragmentPayload = DeepLinkParser.parse("obtainium://app/%ZZ#section")
        assertEquals(DeepLinkRejectReason.INVALID_JSON, (brokenFragmentPayload as DeepLinkAction.Invalid).reason)
    }

    @Test
    fun `obtainium add path, query, and https open add parse supported forges`() {
        val pathAdd = DeepLinkParser.parse(
            "obtainium://add/https://github.com/TeamNewPipe/NewPipe"
        ) as DeepLinkAction.AddAppOrRepo
        assertEquals("github", pathAdd.repoBinding.type)
        assertEquals("TeamNewPipe/NewPipe", pathAdd.repoBinding.repo)
        assertNull(pathAdd.packageName)

        val queryUrl = URLEncoder.encode("https://gitlab.com/fdroid/fdroidclient", "UTF-8")
        val queryAdd = DeepLinkParser.parse(
            "obtainium://add?url=$queryUrl&package=org.fdroid.fdroid&name=F-Droid"
        ) as DeepLinkAction.AddAppOrRepo
        assertEquals("gitlab", queryAdd.repoBinding.type)
        assertEquals("fdroid/fdroidclient", queryAdd.repoBinding.repo)
        assertEquals("org.fdroid.fdroid", queryAdd.packageName)
        assertEquals("F-Droid", queryAdd.appName)

        val codebergUrl = URLEncoder.encode("https://codeberg.org/Freeyourgadget/Gadgetbridge", "UTF-8")
        val httpsAdd = DeepLinkParser.parse(
            "https://durcheins.github.io/apkup/open/add?url=$codebergUrl&package=nodomain.freeyourgadget.gadgetbridge"
        ) as DeepLinkAction.AddAppOrRepo
        assertEquals("codeberg", httpsAdd.repoBinding.type)
        assertEquals("Freeyourgadget/Gadgetbridge", httpsAdd.repoBinding.repo)
        assertEquals("nodomain.freeyourgadget.gadgetbridge", httpsAdd.packageName)

        // GitLab classic subpath and .git cutoff deep links
        val gitlabSubpathAdd = DeepLinkParser.parse(
            "obtainium://add/https://gitlab.com/group/subgroup/project/tree/main"
        ) as DeepLinkAction.AddAppOrRepo
        assertEquals("gitlab", gitlabSubpathAdd.repoBinding.type)
        assertEquals("group/subgroup/project", gitlabSubpathAdd.repoBinding.repo)

        val gitlabGitUrl = URLEncoder.encode("https://invent.kde.org/network/NeoChat.git/blob/main/README.md", "UTF-8")
        val gitlabGitAdd = DeepLinkParser.parse(
            "https://durcheins.github.io/apkup/open/add?url=$gitlabGitUrl"
        ) as DeepLinkAction.AddAppOrRepo
        assertEquals("gitlab", gitlabGitAdd.repoBinding.type)
        assertEquals("invent.kde.org", gitlabGitAdd.repoBinding.resolvedHost)
        assertEquals("network/NeoChat", gitlabGitAdd.repoBinding.repo)
    }

    @Test
    fun `rejects SSRF loopback, LAN, cloud metadata, IPv6 local, and obfuscated integer hosts`() {
        val badHosts = listOf(
            "127.0.0.1",
            "localhost",
            "0.0.0.0",
            "10.0.0.5",
            "172.16.10.1",
            "192.168.1.1",
            "169.254.169.254",
            "[::1]",
            "[fc00::1]",
            "[fe80::1]",
            "nas.local",
            "router.lan",
            "0x7f000001",
            "2130706433"
        )
        for (host in badHosts) {
            val fdroidRes = DeepLinkParser.parse("fdroidrepo://$host/fdroid/repo")
            assertTrue("Expected Invalid for fdroidrepo://$host", fdroidRes is DeepLinkAction.Invalid)

            val fdroidSecureRes = DeepLinkParser.parse("fdroidrepos://$host/fdroid/repo")
            assertTrue("Expected Invalid for fdroidrepos://$host", fdroidSecureRes is DeepLinkAction.Invalid)

            val encoded = URLEncoder.encode("https://$host/fdroid/repo", "UTF-8")
            val appLinkRepo = DeepLinkParser.parse("https://durcheins.github.io/apkup/open/repo?url=$encoded")
            assertTrue("Expected Invalid for open/repo host=$host", appLinkRepo is DeepLinkAction.Invalid)

            val addRes = DeepLinkParser.parse("obtainium://add/https://$host/owner/repo")
            assertTrue("Expected Invalid for obtainium://add/$host", addRes is DeepLinkAction.Invalid)
        }
    }

    @Test
    fun `rejects cleartext http, non-https schemes, and unknown app link hosts`() {
        val insecureInputs = listOf(
            "http://durcheins.github.io/apkup/open/repo?url=https://apt.izzysoft.de/fdroid/repo",
            "fdroidrepo://http://apt.izzysoft.de/fdroid/repo",
            "https://durcheins.github.io/apkup/open/repo?url=http://apt.izzysoft.de/fdroid/repo",
            "obtainium://add/http://github.com/TeamNewPipe/NewPipe",
            "https://durcheins.github.io/apkup/open/add?url=http%3A%2F%2Fgithub.com%2FTeamNewPipe%2FNewPipe",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "https://evil.example.com/apkup/open/repo?url=https://apt.izzysoft.de/fdroid/repo",
            "https://durcheins.github.io/apkup/other/repo?url=https://apt.izzysoft.de/fdroid/repo"
        )
        for (input in insecureInputs) {
            assertTrue("Expected Invalid for $input", DeepLinkParser.parse(input) is DeepLinkAction.Invalid)
        }
    }

    @Test
    fun `rejects embedded credentials and path traversal attempts`() {
        val credentialInputs = listOf(
            "fdroidrepo://user:pass@apt.izzysoft.de/fdroid/repo",
            "fdroidrepos://@apt.izzysoft.de/fdroid/repo",
            "https://user:pass@durcheins.github.io/apkup/open/repo?url=https://apt.izzysoft.de/fdroid/repo",
            "https://durcheins.github.io/apkup/open/repo?url=https%3A%2F%2Fuser%3Apass%40apt.izzysoft.de%2Ffdroid%2Frepo",
            "obtainium://add/https://token@github.com/owner/repo",
            "obtainium://user@add/https://github.com/owner/repo"
        )
        for (input in credentialInputs) {
            val res = DeepLinkParser.parse(input)
            assertEquals("Expected EMBEDDED_CREDENTIALS for $input", DeepLinkRejectReason.EMBEDDED_CREDENTIALS, (res as DeepLinkAction.Invalid).reason)
        }

        val traversalInputs = listOf(
            "fdroidrepo://apt.izzysoft.de/fdroid/../etc/passwd",
            "fdroidrepos://repo.example.org/%2e%2e/secret",
            "fdroidrepos://repo.example.org/%2E%2e/secret",
            "fdroidrepo://repo.example.org/.%2e/secret",
            "fdroidrepo://repo.example.org/.%2E/secret",
            "fdroidrepo://repo.example.org/%2e./secret",
            "fdroidrepo://repo.example.org/%2E./secret",
            "fdroidrepo://repo.example.org/%2e/secret",
            "fdroidrepo://repo.example.org/%2E/secret",
            "https://durcheins.github.io/apkup/open/.%2e/other",
            "https://durcheins.github.io/apkup/open/repo?url=https%3A%2F%2Frepo.example.org%2F..%2Fadmin",
            "https://durcheins.github.io/apkup/open/repo?url=https%3A%2F%2Frepo.example.org%2F.%252e%2Fadmin",
            "obtainium://add/https://github.com/owner/../admin",
            "obtainium://add/https://github.com/owner/%2e./admin",
            "obtainium://add/https://github.com/owner/.%2E/admin",
            "obtainium://add/https://github.com/owner\\repo",
            "obtainium://add/https://github.com/owner%5crepo"
        )
        for (input in traversalInputs) {
            val res = DeepLinkParser.parse(input)
            assertEquals("Expected PATH_TRAVERSAL for $input", DeepLinkRejectReason.PATH_TRAVERSAL, (res as DeepLinkAction.Invalid).reason)
        }

        // Valid root URLs with slashes or dots in query/fragment must not trigger PATH_TRAVERSAL
        val rootWithQuerySlash = DeepLinkParser.parse(
            "fdroidrepo://repo.example.org?name=a/b/.."
        ) as DeepLinkAction.AddFDroidRepo
        assertEquals("https://repo.example.org/repo", rootWithQuerySlash.config.normalizedUrl)
        assertEquals("a/b/..", rootWithQuerySlash.config.name)

        val rootWithFragmentSlash = DeepLinkParser.parse(
            "fdroidrepos://repo.example.org?name=a/b/..#frag/.."
        ) as DeepLinkAction.AddFDroidRepo
        assertEquals("https://repo.example.org/repo", rootWithFragmentSlash.config.normalizedUrl)

        // Normal dots in path segments/filenames remain allowed
        val dottedPathRepo = DeepLinkParser.parse(
            "fdroidrepo://repo.example.org/v1.2.3/my..repo/index.apk"
        ) as DeepLinkAction.AddFDroidRepo
        assertEquals("https://repo.example.org/v1.2.3/my..repo/index.apk", dottedPathRepo.config.normalizedUrl)
    }

    @Test
    fun `rejects oversized payloads, invalid fingerprints, invalid packages, and non-forge domains`() {
        val longSegment = "a".repeat(2100)
        val oversizedUrl = DeepLinkParser.parse("fdroidrepo://repo.example.org/$longSegment")
        assertEquals(DeepLinkRejectReason.PAYLOAD_TOO_LARGE, (oversizedUrl as DeepLinkAction.Invalid).reason)

        val oversizedJson = """{"id":"org.example.app","url":"https://github.com/a/b","pad":"${"x".repeat(270 * 1024)}"}"""
        val encodedBigJson = URLEncoder.encode(oversizedJson, "UTF-8").replace("+", "%20")
        val bigObtainium = DeepLinkParser.parse("obtainium://app/$encodedBigJson")
        assertEquals(DeepLinkRejectReason.PAYLOAD_TOO_LARGE, (bigObtainium as DeepLinkAction.Invalid).reason)

        val badFp = DeepLinkParser.parse("fdroidrepo://repo.example.org/repo?fingerprint=DEAD")
        assertEquals(DeepLinkRejectReason.INVALID_FINGERPRINT, (badFp as DeepLinkAction.Invalid).reason)

        val badPkg = DeepLinkParser.parse(
            "https://durcheins.github.io/apkup/open/add?url=https%3A%2F%2Fgithub.com%2Fa%2Fb&package=../bad"
        )
        assertEquals(DeepLinkRejectReason.INVALID_PACKAGE, (badPkg as DeepLinkAction.Invalid).reason)

        val nonForgeUrls = listOf(
            "obtainium://add/https://f-droid.org/packages/org.example.app",
            "obtainium://add/https://www.apkmirror.com/apk/example/app",
            "obtainium://add/https://arbitrary-blog.example.com/owner/repo"
        )
        for (u in nonForgeUrls) {
            val res = DeepLinkParser.parse(u)
            assertTrue("Expected Invalid for non-forge $u", res is DeepLinkAction.Invalid)
        }

        // ApkUp backup JSON must not be accepted as Obtainium import
        val backupJson = """{"schemaVersion":2,"exportedAtMillis":123456,"customRepoBindings":{}}"""
        val encodedBackup = URLEncoder.encode(backupJson, "UTF-8")
        val backupRes = DeepLinkParser.parse("https://durcheins.github.io/apkup/open/obtainium?data=$encodedBackup")
        assertEquals(DeepLinkRejectReason.INVALID_JSON, (backupRes as DeepLinkAction.Invalid).reason)
    }

    @Test
    fun `rejects empty, null, control chars, and custom non-443 ports`() {
        assertTrue(DeepLinkParser.parse(null) is DeepLinkAction.Invalid)
        assertTrue(DeepLinkParser.parse("   ") is DeepLinkAction.Invalid)
        assertTrue(DeepLinkParser.parse("fdroidrepo://repo.example.org/repo\n") is DeepLinkAction.Invalid)
        assertTrue(DeepLinkParser.parse("fdroidrepo://repo.example.org/repo\u0000") is DeepLinkAction.Invalid)
        assertTrue(DeepLinkParser.parse("fdroidrepo://repo.example.org:8443/repo") is DeepLinkAction.Invalid)
        assertNotNull(DeepLinkParser.parse("fdroidrepo://repo.example.org:443/repo") as? DeepLinkAction.AddFDroidRepo)
        assertEquals(DeepLinkAction.OpenApp, DeepLinkParser.parse("https://durcheins.github.io/apkup/open"))
        assertEquals(DeepLinkAction.OpenApp, DeepLinkParser.parse("https://durcheins.github.io/apkup/open/"))
    }

    @Test
    fun `obtainium add path percent-decodes encoded HTTPS target URLs and rejects broken percent sequences`() {
        val percentEncodedAdd = DeepLinkParser.parse(
            "obtainium://add/https%3A%2F%2Fgithub.com%2FTeamNewPipe%2FNewPipe#frag"
        ) as DeepLinkAction.AddAppOrRepo
        assertEquals("github", percentEncodedAdd.repoBinding.type)
        assertEquals("TeamNewPipe/NewPipe", percentEncodedAdd.repoBinding.repo)

        val brokenPercentAdd = DeepLinkParser.parse(
            "obtainium://add/https%3A%2F%2Fgithub.com%2F%ZZ%2Frepo"
        )
        assertEquals(
            DeepLinkRejectReason.EMPTY_OR_MALFORMED,
            (brokenPercentAdd as DeepLinkAction.Invalid).reason
        )

        val emptyAfterSlash = DeepLinkParser.parse("obtainium://add/   #frag")
        assertEquals(
            DeepLinkRejectReason.EMPTY_OR_MALFORMED,
            (emptyAfterSlash as DeepLinkAction.Invalid).reason
        )
    }

    @Test
    fun `parseObtainiumJsonPayload enforces inner 256 KB UTF-8 byte cap and rejects structurally invalid JSON payloads`() {
        // Multibyte UTF-8 characters ('€' = 1 UTF-16 char, 3 UTF-8 bytes):
        // 90_000 chars -> outer URI length ~90_100 (< MAX_OUTER_URI_LENGTH 266_240),
        // while decoded UTF-8 byte length is ~270_100 (> MAX_OBTAINIUM_PAYLOAD_BYTES 262_144).
        val utf8HeavyJson = """{"id":"org.example.utf8","url":"https://github.com/a/b","pad":"${"€".repeat(90_000)}"}"""
        assertTrue(utf8HeavyJson.length < 120_000)
        assertTrue(utf8HeavyJson.toByteArray(Charsets.UTF_8).size > DeepLinkParser.MAX_OBTAINIUM_PAYLOAD_BYTES)

        val byteCapRejected = DeepLinkParser.parse("obtainium://app/$utf8HeavyJson")
        assertEquals(
            DeepLinkRejectReason.PAYLOAD_TOO_LARGE,
            (byteCapRejected as DeepLinkAction.Invalid).reason
        )

        // Structural JSON rejections across arrays, objects, and primitives
        val invalidJsonPayloads = listOf(
            "[]",
            "[{}]",
            "[123]",
            """{"apps":"not-an-array"}""",
            """{"apps":[]}""",
            """{"apps":[{}]}""",
            """{"apps":[42]}""",
            """{"name":"MissingUrlAndId"}""",
            """{"id":"org.example.onlyid"}""",
            """{"url":"   "}""",
            "\"top-level-primitive\"",
            "12345",
            "true"
        )
        for (payload in invalidJsonPayloads) {
            val encoded = URLEncoder.encode(payload, "UTF-8").replace("+", "%20")
            val res = DeepLinkParser.parse("obtainium://apps/$encoded")
            assertEquals(
                "Expected INVALID_JSON for Obtainium payload: $payload",
                DeepLinkRejectReason.INVALID_JSON,
                (res as DeepLinkAction.Invalid).reason
            )
        }
    }
}
