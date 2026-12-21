package com.apkup.util

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebKitCookieJarTest {

    private class InMemoryCookieStore : WebKitCookieJar.CookieStore {
        val rawSetCookieCalls = mutableMapOf<String, MutableList<String>>()
        private val cookiePairsByUrl = mutableMapOf<String, MutableList<String>>()
        val getCookieRequests = mutableListOf<String>()
        var flushCount = 0

        override fun setCookie(url: String, value: String) {
            rawSetCookieCalls.getOrPut(url) { mutableListOf() }.add(value)
            val pair = value.substringBefore(';').trim()
            if (pair.isNotEmpty()) {
                cookiePairsByUrl.getOrPut(url) { mutableListOf() }.add(pair)
            }
        }

        override fun getCookie(url: String): String? {
            getCookieRequests.add(url)
            val entries = cookiePairsByUrl[url] ?: return null
            return entries.joinToString("; ")
        }

        override fun flush() {
            flushCount++
        }
    }

    @Test
    fun isTrustedApkMirrorHostAcceptsApexSubdomainsCaseAndWhitespace() {
        val trustedHosts = listOf(
            "apkmirror.com",
            "apkmirror.net",
            "www.apkmirror.com",
            "download.apkmirror.com",
            "s.apkmirror.com",
            "cdn.apkmirror.net",
            "sub.cdn.apkmirror.com",
            "APKMIRROR.COM",
            "WWW.ApkMirror.Com",
            "CDN.APKMIRROR.NET",
            "  www.apkmirror.com  ",
            "\tapkmirror.net\n"
        )

        for (host in trustedHosts) {
            assertTrue("Expected host '$host' to be trusted", WebKitCookieJar.isTrustedApkMirrorHost(host))
        }
    }

    @Test
    fun isTrustedApkMirrorHostRejectsSpoofingForeignAndBlankHosts() {
        val untrustedHosts = listOf(
            null,
            "",
            "   ",
            "evilapkmirror.com",
            "notapkmirror.net",
            "evil-apkmirror.com",
            "apkmirror.com.evil.example",
            "www.apkmirror.net.attacker.org",
            "apkmirror.org",
            "apkmirror.co",
            "example.com",
            "github.com"
        )

        for (host in untrustedHosts) {
            assertFalse("Expected host '$host' to be rejected", WebKitCookieJar.isTrustedApkMirrorHost(host))
        }
    }

    @Test
    fun isTrustedApkMirrorHttpUrlRequiresHttpsAndTrustedHost() {
        assertTrue(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://apkmirror.com/".toHttpUrl()))
        assertTrue(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://www.apkmirror.com/apk/test/".toHttpUrl()))
        assertTrue(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://download.apkmirror.com/file.apk".toHttpUrl()))
        assertTrue(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://cdn.apkmirror.net/file.apk".toHttpUrl()))
        assertTrue(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://WWW.APKMIRROR.COM/apk/test/".toHttpUrl()))

        // HTTP downgrades must be rejected
        assertFalse(WebKitCookieJar.isTrustedApkMirrorHttpUrl("http://apkmirror.com/".toHttpUrl()))
        assertFalse(WebKitCookieJar.isTrustedApkMirrorHttpUrl("http://www.apkmirror.com/apk/test/".toHttpUrl()))
        assertFalse(WebKitCookieJar.isTrustedApkMirrorHttpUrl("http://cdn.apkmirror.net/file.apk".toHttpUrl()))

        // Foreign and spoofed HTTPS hosts must be rejected
        assertFalse(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://evil.example/apk/test/".toHttpUrl()))
        assertFalse(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://evilapkmirror.com/apk/test/".toHttpUrl()))
        assertFalse(WebKitCookieJar.isTrustedApkMirrorHttpUrl("https://apkmirror.com.evil.example/".toHttpUrl()))
    }

    @Test
    fun saveAndLoadIsolateCookiesToTrustedApkMirrorUrlsAndFlushOnce() {
        val store = InMemoryCookieStore()
        val jar = WebKitCookieJar { store }

        val apkMirrorUrl = "https://www.apkmirror.com/apk/spotify-ltd/spotify-music/".toHttpUrl()
        val otherApkMirrorUrl = "https://cdn.apkmirror.net/file.apk".toHttpUrl()
        val foreignUrl = "https://evil.example/steal".toHttpUrl()

        val clearanceCookie = Cookie.Builder()
            .name("cf_clearance")
            .value("tok_12345")
            .domain("www.apkmirror.com")
            .path("/")
            .secure()
            .httpOnly()
            .build()

        jar.saveFromResponse(apkMirrorUrl, listOf(clearanceCookie))

        assertEquals(1, store.flushCount)
        assertEquals(1, store.rawSetCookieCalls[apkMirrorUrl.toString()]?.size)

        val loaded = jar.loadForRequest(apkMirrorUrl)
        assertEquals(1, loaded.size)
        assertEquals("cf_clearance", loaded[0].name)
        assertEquals("tok_12345", loaded[0].value)

        // Different trusted URL without saved cookies returns empty without leaking
        assertTrue(jar.loadForRequest(otherApkMirrorUrl).isEmpty())

        // Foreign host never receives cookies and never queries the underlying store
        assertTrue(jar.loadForRequest(foreignUrl).isEmpty())
        assertFalse(store.getCookieRequests.contains(foreignUrl.toString()))
    }

    @Test
    fun saveAndLoadBlockForeignSpoofedAndHttpUrls() {
        val store = InMemoryCookieStore()
        val jar = WebKitCookieJar { store }

        val blockedUrls = listOf(
            "http://www.apkmirror.com/apk/test/".toHttpUrl(),
            "https://evil.example/apk/test/".toHttpUrl(),
            "https://evilapkmirror.com/apk/test/".toHttpUrl(),
            "https://apkmirror.com.evil.example/apk/test/".toHttpUrl()
        )

        for (url in blockedUrls) {
            val cookie = Cookie.Builder()
                .name("cf_clearance")
                .value("secret")
                .domain(url.host)
                .path("/")
                .build()

            jar.saveFromResponse(url, listOf(cookie))
            assertTrue("Expected empty cookies for blocked URL $url", jar.loadForRequest(url).isEmpty())
        }

        assertTrue("No cookies should be stored for blocked URLs", store.rawSetCookieCalls.isEmpty())
        assertTrue("No getCookie calls should be made for blocked URLs", store.getCookieRequests.isEmpty())
        assertEquals("flush() must not be called for blocked URLs", 0, store.flushCount)
    }

    @Test
    fun nullOrThrowingCookieManagerFallsBackGracefully() {
        val url = "https://www.apkmirror.com/apk/test/".toHttpUrl()
        val cookie = Cookie.Builder()
            .name("cf_clearance")
            .value("tok")
            .domain("www.apkmirror.com")
            .path("/")
            .build()

        // Default parameterless constructor on JVM (CookieManager.getInstance() returns null under isReturnDefaultValues = true)
        val defaultJar = WebKitCookieJar()
        defaultJar.saveFromResponse(url, listOf(cookie))
        assertTrue(defaultJar.loadForRequest(url).isEmpty())

        // Explicit null store provider
        val nullStoreJar = WebKitCookieJar { null }
        nullStoreJar.saveFromResponse(url, listOf(cookie))
        assertTrue(nullStoreJar.loadForRequest(url).isEmpty())

        // Throwing store provider
        val throwingProviderJar = WebKitCookieJar { throw IllegalStateException("WebView unavailable") }
        throwingProviderJar.saveFromResponse(url, listOf(cookie))
        assertTrue(throwingProviderJar.loadForRequest(url).isEmpty())

        // Store whose methods throw
        val throwingStore = object : WebKitCookieJar.CookieStore {
            override fun setCookie(url: String, value: String) = throw RuntimeException("set failed")
            override fun getCookie(url: String): String = throw RuntimeException("get failed")
            override fun flush() = throw RuntimeException("flush failed")
        }
        val throwingStoreJar = WebKitCookieJar { throwingStore }
        throwingStoreJar.saveFromResponse(url, listOf(cookie))
        assertTrue(throwingStoreJar.loadForRequest(url).isEmpty())
    }

    @Test
    fun loadForRequestParsesMultipleSemicolonSeparatedCookiesAndIgnoresBlankSegments() {
        val url = "https://www.apkmirror.com/apk/test/".toHttpUrl()
        var storedHeader: String? = "cf_clearance=abc123; __cf_bm=xyz789; ; invalid_segment; session_id=s42"

        val store = object : WebKitCookieJar.CookieStore {
            override fun setCookie(url: String, value: String) = Unit
            override fun getCookie(url: String): String? = storedHeader
            override fun flush() = Unit
        }
        val jar = WebKitCookieJar { store }

        val cookies = jar.loadForRequest(url)
        assertEquals(3, cookies.size)
        assertEquals(
            mapOf(
                "cf_clearance" to "abc123",
                "__cf_bm" to "xyz789",
                "session_id" to "s42"
            ),
            cookies.associate { it.name to it.value }
        )

        // Blank / null cookie strings return empty list
        storedHeader = "   "
        assertTrue(jar.loadForRequest(url).isEmpty())

        storedHeader = null
        assertTrue(jar.loadForRequest(url).isEmpty())
    }
}
