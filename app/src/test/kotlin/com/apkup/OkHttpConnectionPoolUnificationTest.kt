package com.apkup

import com.apkup.application.App
import com.apkup.di.AURORA_CHROME_USER_AGENT
import com.apkup.di.SsrfRedirectGuardInterceptor
import com.apkup.di.SsrfSafeDns
import com.apkup.di.createApkMirrorDownloadClient
import com.apkup.di.createApkMirrorResolverClient
import com.apkup.di.createAuroraDownloaderClient
import com.apkup.di.createCentralOkHttpClient
import com.apkup.di.createDownloaderClient
import com.apkup.repository.ApkMirrorResolver
import com.apkup.util.UserAgentInterceptor
import com.apkup.util.WebKitCookieJar
import com.apkup.util.addUserAgentInterceptor
import com.apkup.util.play.PlayHttpClient
import okhttp3.Cache
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class OkHttpConnectionPoolUnificationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun allSevenProductionClientsShareConnectionPoolDispatcherAndPreserveIsolation() {
        val sharedHttpCache = Cache(tempFolder.newFolder("http_cache"), 25L * 1024L * 1024L)
        val appCacheDir = tempFolder.newFolder("app_cache")
        val dnsGuard = SsrfSafeDns()
        val redirectGuard = SsrfRedirectGuardInterceptor()
        val cookieJar = WebKitCookieJar()
        val defaultUserAgent = "ApkUp/${BuildConfig.VERSION_NAME}"

        val centralClient = createCentralOkHttpClient(sharedHttpCache, dnsGuard, redirectGuard)
        val downloaderClient = createDownloaderClient(centralClient, sharedHttpCache)
        val auroraClient = createAuroraDownloaderClient(centralClient, sharedHttpCache)
        val apkMirrorDownloadClient = createApkMirrorDownloadClient(centralClient, cookieJar)
        val apkMirrorResolverClient = createApkMirrorResolverClient(centralClient, cookieJar)
        val apkMirrorResolver = ApkMirrorResolver(client = apkMirrorResolverClient)
        val noRedirectClient = apkMirrorResolver.noRedirectClient
        val playHttpClient = PlayHttpClient(cache = sharedHttpCache, baseOkHttpClient = centralClient)
        val playOkHttpClient = playHttpClient.okHttpClient
        val imageHttpClient = App.buildImageHttpClient(baseClient = centralClient, cacheDir = appCacheDir)

        val allDerivedClients = mapOf(
            "Downloader.client" to downloaderClient,
            "Downloader.auroraClient" to auroraClient,
            "Downloader.apkMirrorDownloadClient" to apkMirrorDownloadClient,
            "ApkMirrorResolver.client" to apkMirrorResolverClient,
            "ApkMirrorResolver.noRedirectClient" to noRedirectClient,
            "PlayHttpClient.okHttpClient" to playOkHttpClient,
            "App.imageHttpClient" to imageHttpClient
        )

        // Central dispatcher limits
        assertEquals(64, centralClient.dispatcher.maxRequests)
        assertEquals(16, centralClient.dispatcher.maxRequestsPerHost)

        // 1. Every derived client shares the exact same ConnectionPool, Dispatcher, and SSRF guards (without duplication)
        for ((name, derived) in allDerivedClients) {
            assertSame("$name must share central ConnectionPool", centralClient.connectionPool, derived.connectionPool)
            assertSame("$name must share central Dispatcher", centralClient.dispatcher, derived.dispatcher)
            assertSame("$name must inherit central SsrfSafeDns", dnsGuard, derived.dns)

            val ssrfInterceptors = derived.networkInterceptors.filterIsInstance<SsrfRedirectGuardInterceptor>()
            assertEquals("$name must have exactly one SsrfRedirectGuardInterceptor", 1, ssrfInterceptors.size)
            assertSame("$name must share central SsrfRedirectGuardInterceptor", redirectGuard, ssrfInterceptors.single())
        }

        // 2. Cache separation
        assertSame(sharedHttpCache, centralClient.cache)
        assertSame(sharedHttpCache, downloaderClient.cache)
        assertSame(sharedHttpCache, auroraClient.cache)
        assertSame(sharedHttpCache, playOkHttpClient.cache)
        assertNull("apkMirrorDownloadClient must not inherit http_cache", apkMirrorDownloadClient.cache)
        assertNull("apkMirrorResolverClient must not inherit http_cache", apkMirrorResolverClient.cache)
        assertNull("noRedirectClient must not inherit http_cache", noRedirectClient.cache)

        val coilCache = imageHttpClient.cache
        assertNotNull("imageHttpClient must configure coil_http_cache", coilCache)
        assertNotSame("imageHttpClient must not share http_cache", sharedHttpCache, coilCache)
        assertEquals(File(appCacheDir, "coil_http_cache"), coilCache!!.directory)
        assertEquals(20L * 1024L * 1024L, coilCache.maxSize())

        // 3. CookieJar isolation
        assertSame(CookieJar.NO_COOKIES, centralClient.cookieJar)
        assertSame(CookieJar.NO_COOKIES, downloaderClient.cookieJar)
        assertSame(CookieJar.NO_COOKIES, auroraClient.cookieJar)
        assertSame(CookieJar.NO_COOKIES, playOkHttpClient.cookieJar)
        assertSame(CookieJar.NO_COOKIES, imageHttpClient.cookieJar)
        assertSame(cookieJar, apkMirrorDownloadClient.cookieJar)
        assertSame(cookieJar, apkMirrorResolverClient.cookieJar)
        assertSame(cookieJar, noRedirectClient.cookieJar)

        // 4. Individual timeouts & redirect settings
        assertEquals(20_000, centralClient.connectTimeoutMillis)
        assertEquals(30_000, centralClient.readTimeoutMillis)
        assertEquals(20_000, centralClient.writeTimeoutMillis)

        assertEquals(20_000, downloaderClient.connectTimeoutMillis)
        assertEquals(45_000, downloaderClient.readTimeoutMillis)
        assertEquals(20_000, downloaderClient.writeTimeoutMillis)
        assertTrue(downloaderClient.followRedirects)

        assertEquals(20_000, auroraClient.connectTimeoutMillis)
        assertEquals(45_000, auroraClient.readTimeoutMillis)
        assertEquals(20_000, auroraClient.writeTimeoutMillis)
        assertTrue(auroraClient.followRedirects)

        assertEquals(20_000, apkMirrorDownloadClient.connectTimeoutMillis)
        assertEquals(45_000, apkMirrorDownloadClient.readTimeoutMillis)
        assertEquals(20_000, apkMirrorDownloadClient.writeTimeoutMillis)
        assertTrue(apkMirrorDownloadClient.followRedirects)

        assertEquals(20_000, apkMirrorResolverClient.connectTimeoutMillis)
        assertEquals(30_000, apkMirrorResolverClient.readTimeoutMillis)
        assertEquals(20_000, apkMirrorResolverClient.writeTimeoutMillis)
        assertTrue(apkMirrorResolverClient.followRedirects)
        assertEquals(false, noRedirectClient.followRedirects)

        assertEquals(25_000, playOkHttpClient.connectTimeoutMillis)
        assertEquals(25_000, playOkHttpClient.readTimeoutMillis)
        assertEquals(25_000, playOkHttpClient.writeTimeoutMillis)
        assertEquals(45_000, playOkHttpClient.callTimeoutMillis)
        assertTrue(playOkHttpClient.retryOnConnectionFailure)
        assertTrue(playOkHttpClient.followRedirects)
        assertTrue(playOkHttpClient.followSslRedirects)

        assertEquals(15_000, imageHttpClient.connectTimeoutMillis)
        assertEquals(20_000, imageHttpClient.readTimeoutMillis)
        assertEquals(30_000, imageHttpClient.callTimeoutMillis)
        assertTrue(imageHttpClient.followRedirects)

        // 5. User-Agent interceptor isolation
        fun userAgentInterceptors(client: OkHttpClient): List<UserAgentInterceptor> =
            client.networkInterceptors.filterIsInstance<UserAgentInterceptor>() +
                client.interceptors.filterIsInstance<UserAgentInterceptor>()

        assertEquals(listOf(defaultUserAgent), userAgentInterceptors(centralClient).map { it.userAgent })
        assertEquals(listOf(defaultUserAgent), userAgentInterceptors(downloaderClient).map { it.userAgent })
        assertEquals(listOf(defaultUserAgent), userAgentInterceptors(imageHttpClient).map { it.userAgent })
        assertEquals(listOf(AURORA_CHROME_USER_AGENT), userAgentInterceptors(auroraClient).map { it.userAgent })
        assertTrue("apkMirrorDownloadClient must remove inherited UserAgentInterceptor", userAgentInterceptors(apkMirrorDownloadClient).isEmpty())
        assertTrue("apkMirrorResolverClient must remove inherited UserAgentInterceptor", userAgentInterceptors(apkMirrorResolverClient).isEmpty())
        assertTrue("noRedirectClient must not have UserAgentInterceptor", userAgentInterceptors(noRedirectClient).isEmpty())
        assertTrue("PlayHttpClient must remove inherited UserAgentInterceptor", userAgentInterceptors(playOkHttpClient).isEmpty())
    }

    @Test
    fun playHttpClientOneArgConstructorRemainsBackwardCompatible() {
        val cache = Cache(tempFolder.newFolder("play_compat_cache"), 1024L * 1024L)
        val playHttpClient = PlayHttpClient(cache)
        val okClient = playHttpClient.okHttpClient

        assertSame(cache, okClient.cache)
        assertEquals(25_000, okClient.connectTimeoutMillis)
        assertEquals(25_000, okClient.readTimeoutMillis)
        assertEquals(25_000, okClient.writeTimeoutMillis)
        assertEquals(45_000, okClient.callTimeoutMillis)
        assertTrue(okClient.networkInterceptors.filterIsInstance<UserAgentInterceptor>().isEmpty())
    }

    @Test
    fun mockWebServerProvesConnectionReuseAcrossCentralResolverAndDownloaderComparedToIsolatedPools() {
        val server = MockWebServer()
        server.start()
        try {
            val url = server.url("/apkmirror/check")
            val sharedCache = Cache(tempFolder.newFolder("mws_cache"), 1024L * 1024L)
            val cookieJar = CookieJar.NO_COOKIES

            // BEFORE: 3 isolated OkHttpClient instances (separate ConnectionPools) -> 3 TCP connections
            val isolatedConnects = AtomicInteger(0)
            val isolatedListener = object : EventListener() {
                override fun connectEnd(
                    call: Call,
                    inetSocketAddress: InetSocketAddress,
                    proxy: Proxy,
                    protocol: Protocol?
                ) {
                    isolatedConnects.incrementAndGet()
                }
            }
            val isolatedClients = listOf(
                OkHttpClient.Builder().eventListener(isolatedListener).build(),
                OkHttpClient.Builder().eventListener(isolatedListener).build(),
                OkHttpClient.Builder().eventListener(isolatedListener).build()
            )
            repeat(3) { server.enqueue(MockResponse().setBody("ok-$it")) }

            val isolatedSeqNumbers = isolatedClients.mapIndexed { idx, client ->
                client.newCall(Request.Builder().url(server.url("/before/$idx")).build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    resp.body.string()
                }
                server.takeRequest(5, TimeUnit.SECONDS)!!.sequenceNumber
            }
            assertEquals("Isolated pools must open a new connection per client", listOf(0, 0, 0), isolatedSeqNumbers)
            assertEquals("Isolated pools must establish 3 TCP connections", 3, isolatedConnects.get())

            // AFTER: Unified central client + derived ApkMirrorResolver (incl. noRedirectClient) + Downloader
            val sharedConnects = AtomicInteger(0)
            val sharedListener = object : EventListener() {
                override fun connectEnd(
                    call: Call,
                    inetSocketAddress: InetSocketAddress,
                    proxy: Proxy,
                    protocol: Protocol?
                ) {
                    sharedConnects.incrementAndGet()
                }
            }
            val baseClient = OkHttpClient.Builder()
                .dispatcher(Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 16
                })
                .eventListener(sharedListener)
                .cache(sharedCache)
                .addUserAgentInterceptor("ApkUp/${BuildConfig.VERSION_NAME}")
                .build()

            val resolverClient = createApkMirrorResolverClient(baseClient, cookieJar)
            val resolver = ApkMirrorResolver(client = resolverClient)
            val apkMirrorDownloadClient = createApkMirrorDownloadClient(baseClient, cookieJar)
            val standardDownloadClient = createDownloaderClient(baseClient, sharedCache)

            repeat(4) { server.enqueue(MockResponse().setBody("reused-$it")) }

            val unifiedClients = listOf(
                baseClient,
                resolverClient,
                resolver.noRedirectClient,
                apkMirrorDownloadClient
            )
            val unifiedSeqNumbers = unifiedClients.mapIndexed { idx, client ->
                client.newCall(Request.Builder().url(url.newBuilder().encodedPath("/after/$idx").build()).build())
                    .execute()
                    .use { resp ->
                        assertEquals(200, resp.code)
                        resp.body.string()
                    }
                server.takeRequest(5, TimeUnit.SECONDS)!!.sequenceNumber
            }

            // Also verify standard Downloader.client reuses the same connection
            server.enqueue(MockResponse().setBody("reused-4"))
            standardDownloadClient.newCall(Request.Builder().url(server.url("/after/4")).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                resp.body.string()
            }
            val fifthSeq = server.takeRequest(5, TimeUnit.SECONDS)!!.sequenceNumber

            assertEquals(
                "Unified pool must reuse the exact same TCP connection across central, resolver, noRedirect, and downloader clients",
                listOf(0, 1, 2, 3),
                unifiedSeqNumbers
            )
            assertEquals(4, fifthSeq)
            assertEquals("Unified pool must perform only 1 TCP connect across all 5 requests", 1, sharedConnects.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun mockWebServerVerifiesUserAgentHeadersOnTheWire() {
        val server = MockWebServer()
        server.start()
        try {
            val sharedCache = Cache(tempFolder.newFolder("ua_cache"), 1024L * 1024L)
            val appCacheDir = tempFolder.newFolder("ua_coil_cache")
            val defaultUserAgent = "ApkUp/${BuildConfig.VERSION_NAME}"

            val baseClient = OkHttpClient.Builder()
                .cache(sharedCache)
                .addUserAgentInterceptor(defaultUserAgent)
                .build()

            val auroraClient = createAuroraDownloaderClient(baseClient, sharedCache)
            val apkMirrorDownloadClient = createApkMirrorDownloadClient(baseClient, CookieJar.NO_COOKIES)
            val playHttpClient = PlayHttpClient(cache = sharedCache, baseOkHttpClient = baseClient)
            val imageHttpClient = App.buildImageHttpClient(baseClient, appCacheDir)

            repeat(5) { server.enqueue(MockResponse().setBody("ok")) }

            // 1. Central client sends ApkUp/<version>
            baseClient.newCall(Request.Builder().url(server.url("/central")).build()).execute().use { it.body.string() }
            assertEquals(defaultUserAgent, server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("User-Agent"))

            // 2. Aurora client sends Chrome Mobile UA (not ApkUp/<version>)
            auroraClient.newCall(Request.Builder().url(server.url("/aurora")).build()).execute().use { it.body.string() }
            assertEquals(AURORA_CHROME_USER_AGENT, server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("User-Agent"))

            // 3. APKMirror download client does NOT inject ApkUp/<version> and preserves custom Cloudflare bypass UA
            val cfUserAgent = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 CustomBypass/1.0"
            apkMirrorDownloadClient.newCall(
                Request.Builder().url(server.url("/apkmirror")).header("User-Agent", cfUserAgent).build()
            ).execute().use { it.body.string() }
            assertEquals(cfUserAgent, server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("User-Agent"))

            // 4. PlayHttpClient does NOT inject ApkUp/<version> when Play header is absent or custom
            playHttpClient.okHttpClient.newCall(
                Request.Builder().url(server.url("/play")).build()
            ).execute().use { it.body.string() }
            val playUa = server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("User-Agent")
            assertTrue("PlayHttpClient must not send ApkUp default User-Agent (got $playUa)", playUa != defaultUserAgent)

            // 5. App.imageHttpClient sends ApkUp/<version>
            imageHttpClient.newCall(Request.Builder().url(server.url("/coil")).build()).execute().use { it.body.string() }
            assertEquals(defaultUserAgent, server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun productionSourceFilesContainNoExtraIsolatedOkHttpClientBuilders() {
        fun locate(relPath: String): File = listOf(File(relPath), File("app/$relPath")).first { it.isFile }

        val mainModuleSrc = locate("src/main/kotlin/com/apkup/di/MainModule.kt").readText()
        val appSrc = locate("src/main/kotlin/com/apkup/application/App.kt").readText()

        val mainModuleBuilders = Regex("""OkHttpClient\.Builder\(\)""").findAll(mainModuleSrc).count()
        assertEquals(
            "MainModule.kt must contain exactly one OkHttpClient.Builder() for the central singleton",
            1,
            mainModuleBuilders
        )
        assertEquals(
            "App.kt must not construct an isolated OkHttpClient.Builder()",
            0,
            Regex("""OkHttpClient\.Builder\(\)""").findAll(appSrc).count()
        )
        assertTrue(
            "MainModule.kt must wire PlayHttpClient with baseOkHttpClient = get()",
            mainModuleSrc.contains("PlayHttpClient(cache = get(), baseOkHttpClient = get())")
        )
    }
}
