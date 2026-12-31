package com.apkup

import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.repomapping.RepoUrlParser
import com.apkup.data.ui.AppInstalled
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.CodebergRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.RepoMappingManager
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodebergRepositoryTest {

    @Test
    fun repoUrlParserRecognizesCodebergAndSelfHostedForgejo() {
        val cb = RepoUrlParser.parseRepoUrl("https://codeberg.org/freeyourgadget/Gadgetbridge/releases/latest")
        assertNotNull(cb)
        assertTrue(cb!!.isCodeberg)
        assertEquals("freeyourgadget/Gadgetbridge", cb.repo)
        assertEquals("codeberg.org", cb.resolvedHost)

        val forgejo = RepoUrlParser.parseRepoUrl("https://forgejo.example.org/team/my-app", hintSource = "Codeberg")
        assertNotNull(forgejo)
        assertTrue(forgejo!!.isCodeberg)
        assertEquals("team/my-app", forgejo.repo)
        assertEquals("forgejo.example.org", forgejo.resolvedHost)

        val gitlab = RepoUrlParser.parseRepoUrl("https://gitlab.com/videolan/vlc-android/-/releases")
        assertNotNull(gitlab)
        assertTrue(gitlab!!.isGitLab)
        assertEquals("videolan/vlc-android", gitlab.repo)
    }

    @Test
    fun fetchLatestReleaseParsesForgejoV1JsonAndSendsAuthTokenForCodeberg() = runBlocking {
        var capturedUrl = ""
        var capturedAuth: String? = null
        val jsonBody = """
            [
              {
                "tag_name": "v0.84.0",
                "name": "0.84.0",
                "body": "Bugfixes and new devices",
                "published_at": "2026-11-10T10:00:00Z",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "Gadgetbridge-0.84.0.apk",
                    "size": 12345678,
                    "browser_download_url": "https://codeberg.org/attachments/abc",
                    "content_type": "application/vnd.android.package-archive"
                  }
                ]
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                capturedAuth = req.header("Authorization")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("ETag", "\"cb-1\"")
                    .body(jsonBody.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            codebergToken.put("cb_secret_token")
        }
        val repo = CodebergRepository(
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs
        )

        val release = repo.fetchLatestRelease(
            RepoBinding(type = "codeberg", repo = "Freeyourgadget/Gadgetbridge", host = "codeberg.org")
        )
        assertNotNull(release)
        assertEquals("v0.84.0", release!!.tag_name)
        assertEquals("https://codeberg.org/api/v1/repos/Freeyourgadget/Gadgetbridge/releases?draft=false&pre-release=false&limit=10", capturedUrl)
        assertEquals("token cb_secret_token", capturedAuth)

        val apk = ReleaseAssetFilter.findBestApk(release.assets, { it.name })
        assertEquals("Gadgetbridge-0.84.0.apk", apk?.name)

        // Third-party Forgejo instance must NOT receive the Codeberg.org personal access token
        var forgejoAuth: String? = null
        val customClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                forgejoAuth = req.header("Authorization")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val customRepo = CodebergRepository(okHttpClient = customClient, gson = Gson(), prefs = prefs)
        val missing = customRepo.fetchLatestRelease(
            RepoBinding(type = "codeberg", repo = "org/app", host = "git.disroot.org")
        )
        assertNull(missing)
        assertNull(forgejoAuth)
    }

    @Test
    fun http401And403AreCountedAsFailedRequestsInsteadOfSuccess() = runBlocking {
        for (statusCode in listOf(401, 403)) {
            val prefs = Prefs(InMemoryPrefsBackend())
            val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
            manager.setCustomBinding(
                "org.example.cb",
                RepoBinding(type = "codeberg", repo = "org/app", host = "codeberg.org")
            )
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(statusCode)
                        .message("Auth/RateLimit")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()
            val repo = CodebergRepository(okHttpClient = client, gson = Gson(), prefs = prefs, repoMappingManager = manager)
            val result = repo.updates(
                listOf(AppInstalled(name = "CB App", packageName = "org.example.cb", version = "1.0.0", versionCode = 10L))
            ).first()
            assertEquals("HTTP $statusCode must increment failedRequests", 1, result.failedRequests)
            assertEquals("HTTP $statusCode must not count as successfulRequests", 0, result.successfulRequests)
            assertNotNull(result.failureSummary)
        }
    }

    @Test
    fun downloadUrlValidationRejectsUserInfoAndNon443Ports() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        manager.setCustomBinding(
            "org.example.userinfo",
            RepoBinding(type = "codeberg", repo = "org/app1", host = "codeberg.org")
        )
        manager.setCustomBinding(
            "org.example.badport",
            RepoBinding(type = "codeberg", repo = "org/app2", host = "codeberg.org")
        )
        manager.setCustomBinding(
            "org.example.port443",
            RepoBinding(type = "codeberg", repo = "org/app3", host = "codeberg.org")
        )

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url.toString()
                val downloadUrl = when {
                    url.contains("app1") -> "https://user:pass@codeberg.org/attachments/bad1.apk"
                    url.contains("app2") -> "https://codeberg.org:8443/attachments/bad2.apk"
                    else -> "https://codeberg.org:443/attachments/good.apk"
                }
                val body = """
                    [
                      {
                        "tag_name": "v2.0.0",
                        "draft": false,
                        "prerelease": false,
                        "assets": [
                          {
                            "name": "app-2.0.0.apk",
                            "size": 1024,
                            "browser_download_url": "$downloadUrl"
                          }
                        ]
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = CodebergRepository(okHttpClient = client, gson = Gson(), prefs = prefs, repoMappingManager = manager)
        val result = repo.updates(
            listOf(
                AppInstalled(name = "App1", packageName = "org.example.userinfo", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "App2", packageName = "org.example.badport", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "App3", packageName = "org.example.port443", version = "1.0.0", versionCode = 10L)
            )
        ).first()

        assertEquals(1, result.updates.size)
        assertEquals("org.example.port443", result.updates.single().packageName)
    }

    @Test
    fun updatesRejectsLanAssetsForPublicCustomBindingAndAllowsOnlyExactLanHostForSavedLanBinding() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        manager.setCustomBinding("org.cb.public.lanip", RepoBinding(type = "codeberg", repo = "org/app1", host = "codeberg.org"))
        manager.setCustomBinding("org.cb.public.local", RepoBinding(type = "codeberg", repo = "org/app2", host = "codeberg.org"))
        manager.setCustomBinding("org.cb.public.cdn", RepoBinding(type = "codeberg", repo = "org/app3", host = "codeberg.org"))
        manager.setCustomBinding("org.cb.lan.exact", RepoBinding(type = "codeberg", repo = "team/app4", host = "192.168.1.50"))
        manager.setCustomBinding("org.cb.lan.other", RepoBinding(type = "codeberg", repo = "team/app5", host = "192.168.1.50"))
        manager.setCustomBinding("org.cb.lan.local", RepoBinding(type = "codeberg", repo = "team/app6", host = "192.168.1.50"))

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url.toString()
                val downloadUrl = when {
                    url.contains("app1") -> "https://192.168.1.1/attachments/bad1.apk"
                    url.contains("app2") -> "https://router.local/attachments/bad2.apk"
                    url.contains("app3") -> "https://cdn.example.org/attachments/good-cdn.apk"
                    url.contains("app4") -> "https://192.168.1.50/attachments/good-lan.apk"
                    url.contains("app5") -> "https://192.168.1.99/attachments/bad-other-lan.apk"
                    else -> "https://router.local/attachments/bad-other-local.apk"
                }
                val body = """
                    [
                      {
                        "tag_name": "v2.0.0",
                        "draft": false,
                        "prerelease": false,
                        "assets": [
                          {
                            "name": "app-2.0.0.apk",
                            "size": 1024,
                            "browser_download_url": "$downloadUrl"
                          }
                        ]
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = CodebergRepository(okHttpClient = client, gson = Gson(), prefs = prefs, repoMappingManager = manager)
        val result = repo.updates(
            listOf(
                AppInstalled(name = "PubLanIp", packageName = "org.cb.public.lanip", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "PubLocal", packageName = "org.cb.public.local", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "PubCdn", packageName = "org.cb.public.cdn", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "LanExact", packageName = "org.cb.lan.exact", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "LanOther", packageName = "org.cb.lan.other", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "LanLocal", packageName = "org.cb.lan.local", version = "1.0.0", versionCode = 10L)
            )
        ).first()

        val updatedPackages = result.updates.map { it.packageName }.toSet()
        assertEquals(setOf("org.cb.public.cdn", "org.cb.lan.exact"), updatedPackages)
    }

    @Test
    fun parseRepoUrlPrioritizesExplicitGitLabAndGitHubHostsOverCodebergHintAndPreservesSubgroups() {
        val gitlabSubgroup = RepoMappingManager.parseRepoUrlStatic(
            input = "https://gitlab.com/group/sub/app",
            allowLanHosts = true,
            hintSource = "codeberg"
        )
        assertNotNull(gitlabSubgroup)
        assertEquals("gitlab", gitlabSubgroup!!.type)
        assertEquals("gitlab.com", gitlabSubgroup.resolvedHost)
        assertEquals("group/sub/app", gitlabSubgroup.repo)
        assertNull(gitlabSubgroup.port)

        val kdeGitLab = RepoMappingManager.parseRepoUrlStatic(
            input = "https://invent.kde.org/network/neochat/-/releases",
            allowLanHosts = true,
            hintSource = "codeberg"
        )
        assertNotNull(kdeGitLab)
        assertEquals("gitlab", kdeGitLab!!.type)
        assertEquals("invent.kde.org", kdeGitLab.resolvedHost)
        assertEquals("network/neochat", kdeGitLab.repo)

        val customGitLabDashPath = RepoMappingManager.parseRepoUrlStatic(
            input = "https://git.example.org/org/sub/client/-/releases",
            allowLanHosts = false,
            hintSource = "codeberg"
        )
        assertNotNull(customGitLabDashPath)
        assertEquals("gitlab", customGitLabDashPath!!.type)
        assertEquals("git.example.org", customGitLabDashPath.resolvedHost)
        assertEquals("org/sub/client", customGitLabDashPath.repo)

        val forgejo = RepoMappingManager.parseRepoUrlStatic(
            input = "https://forgejo.example.org/team/app",
            allowLanHosts = false,
            hintSource = "codeberg"
        )
        assertNotNull(forgejo)
        assertEquals("codeberg", forgejo!!.type)
        assertEquals("forgejo.example.org", forgejo.resolvedHost)
        assertEquals("team/app", forgejo.repo)

        val githubWithCodebergHint = RepoMappingManager.parseRepoUrlStatic(
            input = "https://github.com/TeamNewPipe/NewPipe",
            allowLanHosts = false,
            hintSource = "codeberg"
        )
        assertNotNull(githubWithCodebergHint)
        assertEquals("github", githubWithCodebergHint!!.type)
        assertEquals("TeamNewPipe/NewPipe", githubWithCodebergHint.repo)

        // Plain owner/repo slug still honors hintSource
        val plainCodebergSlug = RepoMappingManager.parseRepoUrlStatic(
            input = "team/app",
            allowLanHosts = false,
            hintSource = "codeberg"
        )
        assertNotNull(plainCodebergSlug)
        assertEquals("codeberg", plainCodebergSlug!!.type)
        assertEquals("team/app", plainCodebergSlug.repo)
    }

    @Test
    fun parseRepoUrlStripsGitLabSubpathMarkersAndGitCutoffsWhilePreservingEdgeCases() {
        val classicSubpaths = listOf(
            "https://gitlab.com/fdroid/fdroidclient/tree/master" to "fdroid/fdroidclient",
            "https://gitlab.com/fdroid/fdroidclient/blob/main/README.md" to "fdroid/fdroidclient",
            "https://gitlab.com/fdroid/fdroidclient/tags" to "fdroid/fdroidclient",
            "https://gitlab.com/fdroid/fdroidclient/issues" to "fdroid/fdroidclient",
            "https://gitlab.com/fdroid/fdroidclient/commits" to "fdroid/fdroidclient",
            "https://gitlab.com/fdroid/fdroidclient/merge_requests" to "fdroid/fdroidclient",
            "https://gitlab.com/fdroid/fdroidclient/wiki" to "fdroid/fdroidclient",
            "https://gitlab.com/fdroid/fdroidclient/archive" to "fdroid/fdroidclient",
            "https://invent.kde.org/group/subgroup/project/tree/main" to "group/subgroup/project",
            "https://gitlab.com/Owner/App/TREE/main" to "Owner/App",
            "https://gitlab.com/Owner/App.GIT/tags" to "Owner/App",
            "https://gitlab.com/group/app.git/tree/master" to "group/app",
            "https://gitlab.com/group/sub/app.git/custom/path" to "group/sub/app",
            "https://gitlab.com/org/wiki" to "org/wiki",
            "https://gitlab.com/org/tags" to "org/tags",
            "https://gitlab.com/org/releases" to "org/releases",
            "https://gitlab.com/tree/app" to "tree/app",
            "https://gitlab.com/org/sub/wiki/app/-/releases" to "org/sub/wiki/app"
        )
        for ((url, expectedRepo) in classicSubpaths) {
            val parsed = RepoMappingManager.parseRepoUrlStatic(url)
            assertNotNull("Expected valid GitLab binding for $url", parsed)
            assertEquals("gitlab", parsed!!.type)
            assertEquals("Unexpected repo for $url", expectedRepo, parsed.repo)
        }

        // Invalid short or empty-after-.git paths must be rejected
        assertNull(RepoMappingManager.parseRepoUrlStatic("https://gitlab.com/onlyowner/-/tree/master"))
        assertNull(RepoMappingManager.parseRepoUrlStatic("https://gitlab.com/org/.git/tree/main"))
    }

    @Test
    fun parseRepoUrlPreservesAllowedLanPortAndRejectsPortWhenLanDisallowed() {
        val rejected = RepoMappingManager.parseRepoUrlStatic(
            input = "https://git.home.lan:8443/team/app",
            allowLanHosts = false,
            hintSource = "codeberg"
        )
        assertNull(rejected)

        val lanCodeberg = RepoMappingManager.parseRepoUrlStatic(
            input = "https://git.home.lan:8443/team/app",
            allowLanHosts = true,
            hintSource = "codeberg"
        )
        assertNotNull(lanCodeberg)
        assertEquals("codeberg", lanCodeberg!!.type)
        assertEquals("git.home.lan", lanCodeberg.host)
        assertEquals("git.home.lan", lanCodeberg.resolvedHost)
        assertEquals(8443, lanCodeberg.port)
        assertEquals("https://git.home.lan:8443/team/app", lanCodeberg.webUrl)
        assertEquals("codeberg:git.home.lan:8443/team/app", lanCodeberg.canonicalKey())

        // Port 443 is normalized to null
        val lanDefaultPort = RepoMappingManager.parseRepoUrlStatic(
            input = "https://git.home.lan:443/team/app",
            allowLanHosts = true,
            hintSource = "gitlab"
        )
        assertNotNull(lanDefaultPort)
        assertNull(lanDefaultPort!!.port)
        assertEquals("https://git.home.lan/team/app", lanDefaultPort.webUrl)
        assertEquals("gitlab:git.home.lan/team/app", lanDefaultPort.canonicalKey())

        // Gson backwards compatibility when port field is absent in legacy JSON
        val legacyJson = """{"type":"codeberg","repo":"org/app","host":"codeberg.org"}"""
        val deserialized = Gson().fromJson(legacyJson, RepoBinding::class.java)
        assertNull(deserialized.port)
        assertEquals("https://codeberg.org/org/app", deserialized.webUrl)
    }

    @Test
    fun codebergAndGitLabRepositoriesUseConfiguredCustomLanPortAndValidateAssetPorts() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        manager.setCustomBinding(
            "org.lan.codeberg.app",
            RepoBinding(type = "codeberg", repo = "team/app", host = "git.home.lan", port = 8443)
        )
        manager.setCustomBinding(
            "org.lan.codeberg.wrongport",
            RepoBinding(type = "codeberg", repo = "team/wrong", host = "git.home.lan", port = 8443)
        )
        manager.setCustomBinding(
            "org.lan.gitlab.app",
            RepoBinding(type = "gitlab", repo = "group/sub/app", host = "git.home.lan", port = 8443)
        )

        val requestedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val codebergClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                requestedUrls.add(req.url.toString())
                val dlUrl = if (req.url.encodedPath.contains("/wrong/")) {
                    "https://git.home.lan:9443/attachments/wrong.apk"
                } else {
                    "https://git.home.lan:8443/attachments/app-2.0.0.apk"
                }
                val body = """
                    [
                      {
                        "tag_name": "v2.0.0",
                        "draft": false,
                        "prerelease": false,
                        "assets": [
                          {
                            "name": "app-2.0.0.apk",
                            "size": 2048,
                            "browser_download_url": "$dlUrl"
                          }
                        ]
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val codebergRepo = CodebergRepository(
            okHttpClient = codebergClient,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager
        )
        val cbResult = codebergRepo.updates(
            listOf(
                AppInstalled(name = "LanCB", packageName = "org.lan.codeberg.app", version = "1.0.0", versionCode = 1L),
                AppInstalled(name = "LanCBWrong", packageName = "org.lan.codeberg.wrongport", version = "1.0.0", versionCode = 1L)
            )
        ).first()

        assertTrue(
            "Codeberg API request must target port 8443",
            requestedUrls.toList().any {
                it == "https://git.home.lan:8443/api/v1/repos/team/app/releases?draft=false&pre-release=false&limit=10"
            }
        )
        assertEquals(1, cbResult.updates.size)
        assertEquals("org.lan.codeberg.app", cbResult.updates.single().packageName)

        var capturedGitLabUrl = ""
        val gitlabClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedGitLabUrl = req.url.toString()
                val body = """
                    [
                      {
                        "tag_name": "v3.0.0",
                        "name": "3.0.0",
                        "description": "LAN release",
                        "released_at": "2026-12-01T00:00:00Z",
                        "assets": {
                          "count": 1,
                          "links": [
                            {
                              "id": 1,
                              "name": "app-3.0.0.apk",
                              "url": "https://git.home.lan:8443/group/sub/app/uploads/app-3.0.0.apk",
                              "direct_asset_url": "https://git.home.lan:8443/group/sub/app/uploads/app-3.0.0.apk"
                            }
                          ]
                        }
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val gitlabRepo = GitLabRepository(
            okHttpClient = gitlabClient,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager
        )
        val glResult = gitlabRepo.updates(
            listOf(
                AppInstalled(name = "LanGL", packageName = "org.lan.gitlab.app", version = "1.0.0", versionCode = 1L)
            )
        ).first()

        assertEquals(
            "https://git.home.lan:8443/api/v4/projects/group%2Fsub%2Fapp/releases?per_page=10",
            capturedGitLabUrl
        )
        assertEquals(1, glResult.updates.size)
        assertEquals("org.lan.gitlab.app", glResult.updates.single().packageName)

        // Direct asset URL validation checks for configured port vs mismatched port
        assertEquals(
            "https://git.home.lan:8443/uploads/app.apk",
            gitlabRepo.resolveSafeGitLabAssetUrl(
                rawUrl = "/uploads/app.apk",
                expectedHost = "git.home.lan",
                allowLanHost = true,
                expectedPort = 8443
            )
        )
        assertNull(
            gitlabRepo.resolveSafeGitLabAssetUrl(
                rawUrl = "https://git.home.lan:9443/uploads/app.apk",
                expectedHost = "git.home.lan",
                allowLanHost = true,
                expectedPort = 8443
            )
        )
        assertNull(
            gitlabRepo.resolveSafeGitLabAssetUrl(
                rawUrl = "https://gitlab.com:8443/uploads/app.apk",
                expectedHost = "gitlab.com",
                allowLanHost = false,
                expectedPort = null
            )
        )
    }

    @Test
    fun fetchLatestReleaseSendsQueryFiltersAndFindsStableReleaseBehindFivePreReleases() = runBlocking {
        val capturedUrls = mutableListOf<String>()
        val jsonWithFivePreReleasesAndOneStable = """
            [
              { "tag_name": "v2.1.0-rc.5", "draft": false, "prerelease": true, "assets": [{ "name": "app-rc5.apk", "browser_download_url": "https://codeberg.org/a/rc5.apk" }] },
              { "tag_name": "v2.1.0-rc.4", "draft": false, "prerelease": true, "assets": [{ "name": "app-rc4.apk", "browser_download_url": "https://codeberg.org/a/rc4.apk" }] },
              { "tag_name": "v2.1.0-rc.3", "draft": false, "prerelease": true, "assets": [{ "name": "app-rc3.apk", "browser_download_url": "https://codeberg.org/a/rc3.apk" }] },
              { "tag_name": "v2.1.0-rc.2", "draft": false, "prerelease": true, "assets": [{ "name": "app-rc2.apk", "browser_download_url": "https://codeberg.org/a/rc2.apk" }] },
              { "tag_name": "v2.1.0-rc.1", "draft": false, "prerelease": true, "assets": [{ "name": "app-rc1.apk", "browser_download_url": "https://codeberg.org/a/rc1.apk" }] },
              { "tag_name": "v2.0.0", "draft": false, "prerelease": false, "assets": [{ "name": "app-2.0.0.apk", "browser_download_url": "https://codeberg.org/a/2.0.0.apk" }] }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedUrls.add(req.url.toString())
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(jsonWithFivePreReleasesAndOneStable.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = CodebergRepository(okHttpClient = client, gson = Gson(), prefs = prefs)
        val binding = RepoBinding(type = "codeberg", repo = "org/app", host = "codeberg.org")

        val stable = repo.fetchLatestRelease(binding, includePreReleases = false)
        assertNotNull(stable)
        assertEquals("v2.0.0", stable!!.tag_name)
        assertEquals(
            "https://codeberg.org/api/v1/repos/org/app/releases?draft=false&pre-release=false&limit=10",
            capturedUrls[0]
        )

        val pre = repo.fetchLatestRelease(binding, includePreReleases = true)
        assertNotNull(pre)
        assertEquals("v2.1.0-rc.5", pre!!.tag_name)
        assertEquals(
            "https://codeberg.org/api/v1/repos/org/app/releases?draft=false&limit=10",
            capturedUrls[1]
        )
    }

    @Test
    fun updatesCountsMalformedJsonAndHtmlResponsesAsFailedRequestsWhileEmptyArraySucceeds() = runBlocking {
        val malformedPayloads = listOf(
            "<html><body>502 Bad Gateway</body></html>",
            """[{"tag_name": "v2.0.0", "assets": [""",
            ""
        )

        for (payload in malformedPayloads) {
            val prefs = Prefs(InMemoryPrefsBackend())
            val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
            manager.setCustomBinding(
                "org.example.malformed",
                RepoBinding(type = "codeberg", repo = "org/app", host = "codeberg.org")
            )
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(payload.toResponseBody("text/html".toMediaType()))
                        .build()
                })
                .build()

            val repo = CodebergRepository(okHttpClient = client, gson = Gson(), prefs = prefs, repoMappingManager = manager)
            val result = repo.updates(
                listOf(AppInstalled(name = "Malformed", packageName = "org.example.malformed", version = "1.0.0", versionCode = 1L))
            ).first()

            assertEquals("Malformed payload must increment failedRequests", 1, result.failedRequests)
            assertEquals("Malformed payload must not count as successfulRequests", 0, result.successfulRequests)
            assertNotNull("Malformed payload must set failureSummary", result.failureSummary)
        }

        // Empty JSON array [] must still succeed cleanly with 0 updates and 0 failures
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        manager.setCustomBinding(
            "org.example.empty",
            RepoBinding(type = "codeberg", repo = "org/empty", host = "codeberg.org")
        )
        val emptyClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("[]".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val emptyRepo = CodebergRepository(okHttpClient = emptyClient, gson = Gson(), prefs = prefs, repoMappingManager = manager)
        val emptyResult = emptyRepo.updates(
            listOf(AppInstalled(name = "Empty", packageName = "org.example.empty", version = "1.0.0", versionCode = 1L))
        ).first()

        assertEquals(0, emptyResult.failedRequests)
        assertEquals(1, emptyResult.successfulRequests)
        assertTrue(emptyResult.updates.isEmpty())
        assertNull(emptyResult.failureSummary)
    }

    @Test
    fun gitLabCustomLanPortResolvesProjectRelativeUploadLinks() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        manager.setCustomBinding(
            "org.lan.gitlab.relative",
            RepoBinding(type = "gitlab", repo = "group/sub/app", host = "git.home.lan", port = 8443)
        )

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val body = """
                    [
                      {
                        "name": "v4.0.0",
                        "tag_name": "v4.0.0",
                        "description": "Download [app-4.0.0.apk](/uploads/abcdef9876/app-4.0.0.apk)",
                        "released_at": "2026-12-15T12:00:00Z",
                        "assets": {
                          "count": 0,
                          "links": []
                        }
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val gitlabRepo = GitLabRepository(
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager
        )

        assertEquals(
            "https://git.home.lan:8443/group/sub/app/uploads/abcdef9876/app-4.0.0.apk",
            gitlabRepo.resolveSafeGitLabAssetUrl(
                rawUrl = "/uploads/abcdef9876/app-4.0.0.apk",
                expectedHost = "git.home.lan",
                allowLanHost = true,
                expectedPort = 8443,
                repoPath = "group/sub/app"
            )
        )

        val result = gitlabRepo.updates(
            listOf(
                AppInstalled(
                    name = "LanRelativeGL",
                    packageName = "org.lan.gitlab.relative",
                    version = "1.0.0",
                    versionCode = 1L
                )
            )
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        val link = result.updates.single().link as com.apkup.data.ui.Link.Url
        assertEquals(
            "https://git.home.lan:8443/group/sub/app/uploads/abcdef9876/app-4.0.0.apk",
            link.link
        )
    }

    @Test
    fun fetchLatestReleaseSendsIfNoneMatchAndReturnsCachedReleaseOnHttp304() = runBlocking {
        val capturedIfNoneMatch = mutableListOf<String?>()
        var callCount = 0
        val releaseJson = """
            [
              {
                "tag_name": "v2.5.0",
                "name": "2.5.0",
                "body": "Cached release notes",
                "published_at": "2026-12-10T10:00:00Z",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "app-2.5.0.apk",
                    "size": 4096,
                    "browser_download_url": "https://codeberg.org/attachments/app-2.5.0.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedIfNoneMatch += req.header("If-None-Match")
                callCount++
                if (callCount == 1) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"cb-etag-42\"")
                        .body(releaseJson.toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val prefs = Prefs(InMemoryPrefsBackend())
        val repo = CodebergRepository(okHttpClient = client, gson = Gson(), prefs = prefs)
        val binding = RepoBinding(type = "codeberg", repo = "org/etag-app", host = "codeberg.org")

        val first = repo.fetchLatestRelease(binding)
        val second = repo.fetchLatestRelease(binding)

        assertEquals(listOf(null, "\"cb-etag-42\""), capturedIfNoneMatch)
        assertNotNull(first)
        assertNotNull(second)
        assertEquals("v2.5.0", first!!.tag_name)
        assertEquals("v2.5.0", second!!.tag_name)
    }

    @Test
    fun http429ThrowsIoExceptionInFetchLatestReleaseAndIncrementsFailedRequestsInUpdates() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val binding = RepoBinding(type = "codeberg", repo = "org/ratelimited", host = "codeberg.org")
        manager.setCustomBinding("org.example.cb429", binding)

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = CodebergRepository(
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager
        )

        val directFailure = runCatching { repo.fetchLatestRelease(binding) }.exceptionOrNull()
        assertTrue(
            "Expected IOException on HTTP 429, got: $directFailure",
            directFailure is java.io.IOException
        )
        assertTrue(
            "Expected HTTP 429 in message, got: ${directFailure?.message}",
            directFailure?.message?.contains("429") == true
        )

        val result = repo.updates(
            listOf(AppInstalled(name = "CB429", packageName = "org.example.cb429", version = "1.0.0", versionCode = 1L))
        ).first()
        assertEquals(1, result.failedRequests)
        assertEquals(0, result.successfulRequests)
        assertNotNull(result.failureSummary)
        assertTrue(
            "Expected HTTP 429 in failureSummary, got: ${result.failureSummary}",
            result.failureSummary!!.contains("429")
        )
    }

    @Test
    fun inactiveCodebergReturnsZeroSuccessfulRequestsWhenNoAppsMapped() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val failClient = OkHttpClient.Builder().addInterceptor {
            error("Network should not be called when no apps map to Codeberg")
        }.build()
        val repo = CodebergRepository(
            okHttpClient = failClient,
            gson = Gson(),
            prefs = prefs,
            repoMappingManager = manager
        )
        val result = repo.updates(
            listOf(AppInstalled(name = "Unmapped", packageName = "org.example.unmapped.cb", version = "1.0.0", versionCode = 1L))
        ).first()
        assertEquals(0, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertTrue(result.updates.isEmpty())
    }
}
