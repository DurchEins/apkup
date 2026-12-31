package com.apkup

import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.di.SsrfRedirectGuardInterceptor
import com.apkup.di.SsrfSafeDns
import com.apkup.di.createProductionSsrfRedirectGuardInterceptor
import com.apkup.di.createProductionSsrfSafeDns
import com.apkup.di.createScopedLanTestClient
import com.apkup.di.isUserConfiguredLanRepoHost
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.RepoHostValidator
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

class SecuritySsrfAndRedosTest {

    @Test
    fun `RepoHostValidator canonically blocks loopback link-local metadata and obfuscated IPs without DNS`() {
        val alwaysBlocked = listOf(
            "localhost",
            "sub.localhost",
            "localhost.localdomain",
            "ip6-localhost",
            "ip6-loopback",
            "metadata.google.internal",
            "metadata.goog",
            "0.0.0.0",
            "0.1.2.3",
            "127.0.0.1",
            "127.0.0.2",
            "127.255.255.254",
            "169.254.0.1",
            "169.254.169.254",
            "100.64.0.1",
            "100.127.255.254",
            "224.0.0.1",
            "240.0.0.1",
            "255.255.255.255",
            "::",
            "0000:0000:0000:0000:0000:0000:0000:0000",
            "::1",
            "[::1]",
            "0:0:0:0:0:0:0:1",
            "0000:0000:0000:0000:0000:0000:0000:0001",
            "0:0::1",
            "fe80::1",
            "[fe80::1]",
            "febf::1234",
            "ff02::1",
            "fd00:ec2::254", // AWS IPv6 IMDS
            "::ffff:127.0.0.1",
            "::ffff:7f00:1",
            "0:0:0:0:0:ffff:127.0.0.1",
            "::ffff:169.254.169.254",
            "::ffff:a9fe:a9fe",
            "::127.0.0.1",
            "64:ff9b::127.0.0.1",
            "64:ff9b::169.254.169.254",
            "2002:7f00:0001::1",
            "0x7f000001",
            "017700000001",
            "2130706433",
            "0177.0.0.1",
            "0x7f.0.0.1",
            "0x7f.0x0.0x0.0x1",
            "127.1",
            "127.0.1",
            "192.168.01.1",
            "010.0.0.1",
            "[::1",
            "::1]",
            "[[::1]]",
            "[github.com]",
            "1::2::3",
            ":::1"
        )
        for (host in alwaysBlocked) {
            assertFalse("Must block '$host' (allowLanHosts=false)", RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = false))
            assertFalse("Must block '$host' (allowLanHosts=true)", RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = true))
        }

        val lanHosts = listOf(
            "10.0.0.5",
            "172.16.0.1",
            "172.31.255.1",
            "192.168.1.50",
            "fc00::1",
            "fd12:3456:789a::1",
            "[fd00::1234]",
            "fec0::1",
            "::ffff:192.168.1.50",
            "::ffff:c0a8:0132",
            "gitlab.local",
            "forgejo.lan",
            "gitea"
        )
        for (lan in lanHosts) {
            assertFalse("Must block LAN '$lan' when allowLanHosts=false", RepoHostValidator.isAllowedRepoHost(lan, allowLanHosts = false))
            assertTrue("Must allow LAN '$lan' when allowLanHosts=true", RepoHostValidator.isAllowedRepoHost(lan, allowLanHosts = true))
        }

        val publicHosts = listOf(
            "github.com",
            "invent.kde.org",
            "93.184.216.34",
            "2606:2800:220:1:248:1893:25c8:1946"
        )
        for (pub in publicHosts) {
            assertTrue("Must allow public '$pub' (allowLanHosts=false)", RepoHostValidator.isAllowedRepoHost(pub, allowLanHosts = false))
            assertTrue("Must allow public '$pub' (allowLanHosts=true)", RepoHostValidator.isAllowedRepoHost(pub, allowLanHosts = true))
        }
    }

    @Test
    fun `RepoHostValidator enforces IPv4-translated, NAT64, and 6to4 embedded IPv4 SSRF rules across allowLanHosts modes`() {
        // 1. IPv4-translated ::ffff:0:0:0/96 (RFC 2765: bytes 8..9 = ffff, 10..11 = 0000, 12..15 = IPv4)
        val alwaysBlockedTranslated = listOf(
            "0:0:0:0:ffff:0:127.0.0.1",
            "0:0:0:0:ffff:0:7f00:0001",
            "[0:0:0:0:ffff:0:127.0.0.1]",
            "0:0:0:0:ffff:0:169.254.169.254",
            "0:0:0:0:ffff:0:a9fe:a9fe",
            "0:0:0:0:ffff:0:0.0.0.0"
        )
        for (host in alwaysBlockedTranslated) {
            assertFalse("Must block translated '$host' (allowLanHosts=false)", RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = false))
            assertFalse("Must block translated '$host' (allowLanHosts=true)", RepoHostValidator.isAllowedRepoHost(host, allowLanHosts = true))
        }

        // 2. Embedded RFC1918 LAN IPs in IPv4-translated (::ffff:0:0:0/96), NAT64 (64:ff9b::/96), and 6to4 (2002::/16)
        val embeddedLanHosts = listOf(
            "0:0:0:0:ffff:0:192.168.1.50",
            "0:0:0:0:ffff:0:10.0.0.5",
            "0:0:0:0:ffff:0:172.16.10.1",
            "64:ff9b::192.168.1.50",
            "64:ff9b::10.0.0.5",
            "64:ff9b::ac10:0001",
            "2002:c0a8:0132::1", // 192.168.1.50
            "2002:0a00:0005::1", // 10.0.0.5
            "2002:ac1f:ffff::1"  // 172.31.255.255
        )
        for (lan in embeddedLanHosts) {
            assertFalse("Must block embedded LAN '$lan' when allowLanHosts=false", RepoHostValidator.isAllowedRepoHost(lan, allowLanHosts = false))
            assertTrue("Must allow embedded LAN '$lan' when allowLanHosts=true", RepoHostValidator.isAllowedRepoHost(lan, allowLanHosts = true))
        }

        // 3. Embedded public IPv4 (93.184.216.34 = 5db8:d822) allowed regardless of allowLanHosts
        val embeddedPublicHosts = listOf(
            "0:0:0:0:ffff:0:93.184.216.34",
            "64:ff9b::93.184.216.34",
            "2002:5db8:d822::1"
        )
        for (pub in embeddedPublicHosts) {
            assertTrue("Must allow embedded public '$pub' (allowLanHosts=false)", RepoHostValidator.isAllowedRepoHost(pub, allowLanHosts = false))
            assertTrue("Must allow embedded public '$pub' (allowLanHosts=true)", RepoHostValidator.isAllowedRepoHost(pub, allowLanHosts = true))
        }
    }

    @Test
    fun `SsrfSafeDns blocks private loopback and metadata DNS resolutions for public hosts while allowing configured LAN`() {
        val publicAddr = InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
        val loopbackV4 = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val metadataV4 = InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))
        val lanV4 = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 50))
        val loopbackV6 = InetAddress.getByAddress(ByteArray(16).apply { this[15] = 1 })
        val linkLocalV6 = InetAddress.getByAddress(byteArrayOf(0xFE.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))
        val ulaV6 = InetAddress.getByAddress(byteArrayOf(0xFD.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))

        val fakeDelegate = Dns { hostname ->
            when (hostname) {
                "public.example.com" -> listOf(publicAddr)
                "rebind-loopback.example.com" -> listOf(loopbackV4)
                "rebind-metadata.example.com" -> listOf(metadataV4)
                "rebind-lan.example.com" -> listOf(lanV4)
                "rebind-v6-loopback.example.com" -> listOf(loopbackV6)
                "rebind-v6-linklocal.example.com" -> listOf(linkLocalV6)
                "rebind-v6-ula.example.com" -> listOf(ulaV6)
                "forgejo.local" -> listOf(lanV4)
                "evil-forgejo.local" -> listOf(metadataV4)
                else -> emptyList()
            }
        }
        val safeDns = SsrfSafeDns(
            delegate = fakeDelegate,
            isAllowedLanHost = { host -> host == "forgejo.local" || host == "evil-forgejo.local" }
        )

        assertEquals(listOf(publicAddr), safeDns.lookup("public.example.com"))
        assertEquals(listOf(lanV4), safeDns.lookup("forgejo.local"))

        val blockedDomains = listOf(
            "rebind-loopback.example.com",
            "rebind-metadata.example.com",
            "rebind-lan.example.com",
            "rebind-v6-loopback.example.com",
            "rebind-v6-linklocal.example.com",
            "rebind-v6-ula.example.com",
            "evil-forgejo.local",
            "localhost"
        )
        for (domain in blockedDomains) {
            assertThrows("Expected DNS SSRF block for $domain", UnknownHostException::class.java) {
                safeDns.lookup(domain)
            }
        }
    }

    @Test
    fun `SsrfRedirectGuardInterceptor blocks unsafe redirects from public hosts while allowing configured LAN redirects`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.putCustomRepoBinding("org.lan.app", RepoBinding(type = "codeberg", repo = "team/app", host = "192.168.1.50"))

        assertTrue(isUserConfiguredLanRepoHost(prefs, "192.168.1.50"))
        assertFalse(isUserConfiguredLanRepoHost(prefs, "10.0.0.99"))
        assertFalse(isUserConfiguredLanRepoHost(prefs, "github.com"))
        assertFalse(isUserConfiguredLanRepoHost(prefs, "169.254.169.254"))

        val guard = SsrfRedirectGuardInterceptor(
            isAllowedLanHost = { host -> isUserConfiguredLanRepoHost(prefs, host) },
            allowInitialDirectLanHosts = false
        )

        fun executeWithRedirect(initialUrl: String, locationHeader: String?): Response {
            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .addInterceptor(guard)
                .addInterceptor { chain ->
                    val builder = Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                    if (locationHeader != null) {
                        builder.code(302).message("Found").header("Location", locationHeader)
                            .body("".toResponseBody(null))
                    } else {
                        builder.code(200).message("OK").body("ok".toResponseBody(null))
                    }
                    builder.build()
                }
                .build()
            return client.newCall(Request.Builder().url(initialUrl).build()).execute()
        }

        // Public -> Public redirect allowed
        executeWithRedirect("https://github.com/org/repo", "https://objects.githubusercontent.com/app.apk").use {
            assertEquals(302, it.code)
        }

        // Public -> Metadata / Loopback / LAN redirects blocked (even to a configured LAN host!)
        val blockedPublicTargets = listOf(
            "http://169.254.169.254/latest/meta-data",
            "https://127.0.0.1/admin",
            "https://[::1]/admin",
            "https://[::ffff:127.0.0.1]/admin",
            "https://192.168.1.50/secret",
            "https://10.0.0.5/secret",
            "https://gitlab.local/secret",
            "//169.254.169.254/latest/meta-data",
            listOf("https://", "user", ":", "pass", "@github.com/org/repo").joinToString("")
        )
        for (target in blockedPublicTargets) {
            assertThrows("Expected redirect block for $target", IOException::class.java) {
                executeWithRedirect("https://github.com/org/repo", target).close()
            }
        }

        // Configured LAN -> Same configured LAN redirect allowed
        executeWithRedirect("https://192.168.1.50/team/app", "https://192.168.1.50/team/app/releases/download/app.apk").use {
            assertEquals(302, it.code)
        }

        // Configured LAN -> Metadata / Loopback / unconfigured LAN IP blocked
        for (target in listOf("http://169.254.169.254/latest/meta-data", "https://127.0.0.1/", "https://10.0.0.99/")) {
            assertThrows("Expected LAN redirect block for $target", IOException::class.java) {
                executeWithRedirect("https://192.168.1.50/team/app", target).close()
            }
        }

        // Unconfigured direct LAN blocked when allowInitialDirectLanHosts=false
        assertThrows(IOException::class.java) {
            executeWithRedirect("https://10.0.0.99/team/app", null).close()
        }
    }

    @Test
    fun `production SSRF DNS and redirect guard block unconfigured LAN IPs and local domains while allowing configured LAN`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.putCustomRepoBinding("org.lan.saved", RepoBinding(type = "codeberg", repo = "team/app", host = "192.168.1.50"))
        prefs.putCustomRepoBinding("org.lan.local", RepoBinding(type = "gitlab", repo = "team/app", host = "forgejo.local"))

        val publicAddr = InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
        val savedLanAddr = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 50))
        val unconfiguredLanAddr = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1))
        val loopbackAddr = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val metadataAddr = InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))

        val fakeDelegate = Dns { hostname ->
            when (hostname) {
                "public.example.com" -> listOf(publicAddr)
                "192.168.1.50", "forgejo.local" -> listOf(savedLanAddr)
                "192.168.1.1", "router.local" -> listOf(unconfiguredLanAddr)
                "127.0.0.1" -> listOf(loopbackAddr)
                "169.254.169.254" -> listOf(metadataAddr)
                else -> emptyList()
            }
        }

        val prodDns = createProductionSsrfSafeDns(prefs, delegate = fakeDelegate)
        val prodGuard = createProductionSsrfRedirectGuardInterceptor(prefs)

        // Configured LAN hosts and public hosts resolve cleanly
        assertEquals(listOf(publicAddr), prodDns.lookup("public.example.com"))
        assertEquals(listOf(savedLanAddr), prodDns.lookup("192.168.1.50"))
        assertEquals(listOf(savedLanAddr), prodDns.lookup("forgejo.local"))

        // Unconfigured LAN IP and .local domain must be blocked by production SsrfSafeDns
        for (blocked in listOf("192.168.1.1", "router.local", "127.0.0.1", "169.254.169.254")) {
            assertThrows("Production SsrfSafeDns must block $blocked", UnknownHostException::class.java) {
                prodDns.lookup(blocked)
            }
        }

        fun executeDirect(url: String, guard: SsrfRedirectGuardInterceptor, locationHeader: String? = null): Response {
            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .addInterceptor(guard)
                .addInterceptor { chain ->
                    val builder = Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                    if (locationHeader != null) {
                        builder.code(302).message("Found").header("Location", locationHeader)
                            .body("".toResponseBody(null))
                    } else {
                        builder.code(200).message("OK").body("ok".toResponseBody(null))
                    }
                    builder.build()
                }
                .build()
            return client.newCall(Request.Builder().url(url).build()).execute()
        }

        // Configured LAN direct requests succeed
        executeDirect("https://192.168.1.50/api/v1/repos/team/app/releases", prodGuard).use {
            assertEquals(200, it.code)
        }
        executeDirect("https://forgejo.local/api/v4/projects/team%2Fapp/releases", prodGuard).use {
            assertEquals(200, it.code)
        }

        // Unconfigured LAN direct requests fail under production SsrfRedirectGuardInterceptor
        for (blockedUrl in listOf(
            "https://192.168.1.1/app.apk",
            "https://router.local/app.apk",
            "https://127.0.0.1/admin",
            "https://169.254.169.254/latest/meta-data"
        )) {
            assertThrows("Production SsrfRedirectGuardInterceptor must block $blockedUrl", IOException::class.java) {
                executeDirect(blockedUrl, prodGuard).close()
            }
        }
    }

    @Test
    fun `createScopedLanTestClient allows only the unsaved target LAN host without exposing other LAN hosts`() {
        val prefs = Prefs(InMemoryPrefsBackend()) // No saved LAN bindings
        val targetLanAddr = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 50))
        val otherLanAddr = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 99))
        val loopbackAddr = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val metadataAddr = InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))

        val fakeDelegate = Dns { hostname ->
            when (hostname) {
                "192.168.1.50", "forgejo.local" -> listOf(targetLanAddr)
                "192.168.1.99", "router.local" -> listOf(otherLanAddr)
                "127.0.0.1" -> listOf(loopbackAddr)
                "169.254.169.254" -> listOf(metadataAddr)
                else -> emptyList()
            }
        }

        val baseClient = OkHttpClient.Builder()
            .dns(createProductionSsrfSafeDns(prefs, delegate = fakeDelegate))
            .addNetworkInterceptor(createProductionSsrfRedirectGuardInterceptor(prefs))
            .build()

        // Base client blocks the unsaved LAN host
        assertThrows(UnknownHostException::class.java) {
            baseClient.dns.lookup("192.168.1.50")
        }

        // Scoped client for 192.168.1.50 allows only 192.168.1.50
        val scopedClient = createScopedLanTestClient(baseClient, "192.168.1.50", delegateDns = fakeDelegate)
        assertEquals(listOf(targetLanAddr), scopedClient.dns.lookup("192.168.1.50"))
        for (blocked in listOf("192.168.1.99", "router.local", "127.0.0.1", "169.254.169.254")) {
            assertThrows("Scoped DNS must block $blocked", UnknownHostException::class.java) {
                scopedClient.dns.lookup(blocked)
            }
        }

        val scopedGuards = scopedClient.networkInterceptors.filterIsInstance<SsrfRedirectGuardInterceptor>()
        assertEquals("Scoped client must replace (not duplicate) SsrfRedirectGuardInterceptor", 1, scopedGuards.size)
        val scopedGuard = scopedGuards.single()

        fun runGuard(url: String, locationHeader: String? = null): Response {
            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .addInterceptor(scopedGuard)
                .addInterceptor { chain ->
                    val builder = Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                    if (locationHeader != null) {
                        builder.code(302).message("Found").header("Location", locationHeader)
                            .body("".toResponseBody(null))
                    } else {
                        builder.code(200).message("OK").body("ok".toResponseBody(null))
                    }
                    builder.build()
                }
                .build()
            return client.newCall(Request.Builder().url(url).build()).execute()
        }

        // Target LAN host direct request and same-host redirect succeed
        runGuard("https://192.168.1.50/api/v4/projects/team%2Fapp/releases").use {
            assertEquals(200, it.code)
        }
        runGuard("https://192.168.1.50/api/v4/projects/team%2Fapp/releases", "https://192.168.1.50/releases/latest").use {
            assertEquals(302, it.code)
        }

        // Other LAN hosts and always-blocked targets fail both directly and via redirect
        for (blockedUrl in listOf("https://192.168.1.99/secret", "https://router.local/secret", "https://127.0.0.1/", "http://169.254.169.254/latest/meta-data")) {
            assertThrows("Scoped guard must block direct $blockedUrl", IOException::class.java) {
                runGuard(blockedUrl).close()
            }
            assertThrows("Scoped guard must block redirect to $blockedUrl", IOException::class.java) {
                runGuard("https://192.168.1.50/api/v4/projects/team%2Fapp/releases", blockedUrl).close()
            }
        }

        // Base client remains hardened after creating the scoped client
        assertThrows(UnknownHostException::class.java) {
            baseClient.dns.lookup("192.168.1.50")
        }

        // Scoped client for .local host allows only forgejo.local
        val scopedLocalClient = createScopedLanTestClient(baseClient, "forgejo.local", delegateDns = fakeDelegate)
        assertEquals(listOf(targetLanAddr), scopedLocalClient.dns.lookup("forgejo.local"))
        assertThrows(UnknownHostException::class.java) {
            scopedLocalClient.dns.lookup("router.local")
        }
    }

    @Test
    fun `ReleaseAssetFilter rejects optional and nested ReDoS patterns while keeping legitimate asset regexes`() {
        val unsafePatterns = listOf(
            "((a|b)?)+",
            "([a-z]{0,1})+",
            "(a?)+",
            "((a)?)+",
            "([a-z]?)*",
            "(a{0,1})*",
            "((a|b){0,1})+",
            "((a|aa))+",
            "(a?b?)+",
            "([a-z]{0,3})+",
            "(a+){0,5}",
            "(a+)+",
            "(.*)*\\.apk$"
        )
        for (pattern in unsafePatterns) {
            assertFalse("ReDoS pattern '$pattern' must be rejected", ReleaseAssetFilter.isValidRegex(pattern))
        }

        val safePatterns = listOf(
            ".*arm64-v8a.*\\.apk$",
            "^Signal-Android-.*\\.apk$",
            "^(?!.*debug).*\\.apk$",
            "^(?!.*(?:arm32|x86)).*$",
            ".*(arm64|universal).*\\.apk$",
            "(arm64|universal)?\\.apk$",
            "(?:[a-z]+)\\.apk",
            "(?i)^app-release-arm64\\.apk$"
        )
        for (pattern in safePatterns) {
            assertTrue("Valid asset filter '$pattern' must remain allowed", ReleaseAssetFilter.isValidRegex(pattern))
        }
    }
}
