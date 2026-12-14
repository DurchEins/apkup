package com.apkup

import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.di.SsrfRedirectGuardInterceptor
import com.apkup.di.SsrfSafeDns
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
