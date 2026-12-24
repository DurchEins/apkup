package com.apkup.repository

import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ApkMirrorCloudflareBypassTest {

    @Test
    fun extractCookieValueHandlesNullEmptyAndBlankInputs() {
        assertNull(AndroidApkMirrorCloudflareBypass.extractCookieValue(null, "cf_clearance"))
        assertNull(AndroidApkMirrorCloudflareBypass.extractCookieValue("", "cf_clearance"))
        assertNull(AndroidApkMirrorCloudflareBypass.extractCookieValue("   \t  ", "cf_clearance"))
    }

    @Test
    fun extractCookieValueParsesSingleMultipleAndWhitespacePaddedCookies() {
        assertEquals(
            "token123",
            AndroidApkMirrorCloudflareBypass.extractCookieValue("cf_clearance=token123", "cf_clearance")
        )
        assertEquals(
            "abc_xyz-99",
            AndroidApkMirrorCloudflareBypass.extractCookieValue(
                "foo=1; cf_clearance=abc_xyz-99; __cf_bm=bar",
                "cf_clearance"
            )
        )
        assertEquals(
            "spaced_val",
            AndroidApkMirrorCloudflareBypass.extractCookieValue(
                "  a=1 ;  cf_clearance=  spaced_val  ; b=2 ",
                "cf_clearance"
            )
        )
        // Base64 or values containing '=' must preserve everything after the first '='
        assertEquals(
            "abc=def==",
            AndroidApkMirrorCloudflareBypass.extractCookieValue(
                "cf_clearance=abc=def==; other=1",
                "cf_clearance"
            )
        )
    }

    @Test
    fun extractCookieValueRejectsEmptyValuesAndPrefixCollisions() {
        assertNull(
            AndroidApkMirrorCloudflareBypass.extractCookieValue("cf_clearance=; other=1", "cf_clearance")
        )
        assertNull(
            AndroidApkMirrorCloudflareBypass.extractCookieValue("cf_clearance=   ; other=1", "cf_clearance")
        )
        // Prefix/suffix collisions must not match
        assertNull(
            AndroidApkMirrorCloudflareBypass.extractCookieValue(
                "my_cf_clearance=wrong; cf_clearance_v2=also_wrong",
                "cf_clearance"
            )
        )
        // Exact match after a prefix collision must still succeed
        assertEquals(
            "exact_value",
            AndroidApkMirrorCloudflareBypass.extractCookieValue(
                "cf_clearance_v2=wrong; my_cf_clearance=wrong2; cf_clearance=exact_value",
                "cf_clearance"
            )
        )
        // Missing cookie
        assertNull(
            AndroidApkMirrorCloudflareBypass.extractCookieValue("session=1; __cf_bm=2", "cf_clearance")
        )
    }

    @Test
    fun solveUrlGuardRejectsHttpForeignSpoofedAndInvalidUrlsImmediately() = runBlocking {
        val bypass = AndroidApkMirrorCloudflareBypass(ContextWrapper(null))

        val rejectedUrls = listOf(
            "http://www.apkmirror.com/apk/spotify-ltd/spotify-music/",
            "http://apkmirror.net/apk/test/",
            "https://evil.example/apk/test/",
            "https://evilapkmirror.com/apk/test/",
            "https://apkmirror.com.evil.example/apk/test/",
            "not-a-valid-url",
            "",
            "   ",
            "javascript:alert(1)",
            "file:///etc/passwd"
        )

        for (url in rejectedUrls) {
            assertFalse(
                "Expected solve() URL guard to immediately reject '$url'",
                bypass.solve(url, timeoutMs = 100L)
            )
        }

        assertNull(bypass.getResolvedHtml("https://www.apkmirror.com/apk/spotify-ltd/spotify-music/"))
        assertNull(bypass.getInterceptedDownloadUrl())
    }

    @Test
    fun initialCacheAccessorsReturnNullBeforeSolve() {
        val bypass = AndroidApkMirrorCloudflareBypass(ContextWrapper(null))

        assertNull(bypass.getResolvedHtml("https://www.apkmirror.com/apk/test/"))
        assertNull(bypass.getInterceptedDownloadUrl())
    }

    @Test
    fun isInterceptableDownloadUriRejectsRegularApkMirrorPagesAndAllowsBinaryOrDownloadPhpTargets() {
        // Must NOT falsely match ".apkm" inside "www.apkmirror.com"
        assertFalse(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "www.apkmirror.com",
                path = "/apk/discord-inc/discord-chat-for-gamers/discord-chat-for-gamers-262-12-release/"
            )
        )
        assertFalse(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "www.apkmirror.com",
                path = "/apk/uber-technologies-inc/uber/uber-4-560-release/uber-4-560-android-apk-download/download/"
            )
        )
        assertFalse(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "http",
                host = "download.apkmirror.com",
                path = "/secure/file.apk"
            )
        )
        assertFalse(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "evil.example",
                path = "/malware.apk"
            )
        )

        // Must accept direct CDN hosts, binary extensions on path, and both APKMirror download.php theme paths
        org.junit.Assert.assertTrue(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "download.apkmirror.com",
                path = "/secure/2026/discord.apkm"
            )
        )
        org.junit.Assert.assertTrue(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "s.apkmirror.com",
                path = "/cdn/app.apk"
            )
        )
        org.junit.Assert.assertTrue(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "www.apkmirror.com",
                path = "/wp-content/themes/APKMirror/download.php"
            )
        )
        org.junit.Assert.assertTrue(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "www.apkmirror.com",
                path = "/wp-content/themes/responsive-mobile/download.php"
            )
        )
        org.junit.Assert.assertTrue(
            AndroidApkMirrorCloudflareBypass.isInterceptableDownloadUri(
                scheme = "https",
                host = "www.apkmirror.com",
                path = "/files/release.apkm"
            )
        )
    }
}
