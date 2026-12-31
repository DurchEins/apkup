package com.apkup

import com.apkup.data.starred.ApkManifestRangeReader
import com.apkup.data.starred.RemoteApkMetadata
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorResolver
import com.apkup.util.AutoUpdateAbortReason
import com.apkup.util.AutoUpdateNotifier
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.InstallPart
import com.apkup.util.SessionInstaller
import com.apkup.util.ShizukuBridge
import com.apkup.worker.ShizukuAutoUpdateRunner
import com.apkup.worker.UpdateFailureStore
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Track2WelleCRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `#23 ApkManifestRangeReader extracts package minSdk targetSdk and bundled ABIs and fails open on non-206`() = runBlocking {
        val axml = buildBinaryManifestWithSdk(
            packageName = "com.example.rangecompat",
            minSdk = 35,
            targetSdk = 36
        )
        val apkBytes = ByteArrayOutputStream().also { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(axml)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("lib/arm64-v8a/libnative.so"))
                zos.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("lib/x86_64/libnative.so"))
                zos.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
                zos.closeEntry()
            }
        }.toByteArray()

        val rangeClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.method == "HEAD") {
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Length", apkBytes.size.toString())
                        .body("".toResponseBody(null))
                        .build()
                }
                val range = req.header("Range").orEmpty()
                val parts = range.removePrefix("bytes=").split("-")
                val start = parts[0].toInt()
                val end = parts[1].toInt().coerceAtMost(apkBytes.size - 1)
                val slice = apkBytes.copyOfRange(start, end + 1)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Range", "bytes $start-$end/${apkBytes.size}")
                    .body(slice.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()

        val meta = ApkManifestRangeReader.readRemoteApkMetadata(
            okHttpClient = rangeClient,
            apkUrl = "http://localhost:8080/app.apk",
            allowLoopbackForTest = true,
            requirePartialContent = true
        )
        assertNotNull(meta)
        assertEquals("com.example.rangecompat", meta!!.packageName)
        assertEquals(35, meta.minSdkVersion)
        assertEquals(36, meta.targetSdkVersion)
        assertEquals(setOf("arm64-v8a", "x86_64"), meta.bundledAbis)

        // Fail-open when server returns HTTP 200 instead of 206
        val noRangeClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(apkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()
        val failOpenMeta = ApkManifestRangeReader.readRemoteApkMetadata(
            okHttpClient = noRangeClient,
            apkUrl = "http://localhost:8080/app.apk",
            allowLoopbackForTest = true,
            requirePartialContent = true
        )
        assertNull("requirePartialContent=true must fail open on non-206 responses", failOpenMeta)
    }

    @Test
    fun `#23 Prefs caches incompatible releases when versionCode is 0 and runner skips full download`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            autoInstallUpdates.put(true)
        }
        assertFalse(prefs.isVersionMarkedIncompatible("com.example.gh", 0L, "v2.5.0"))
        prefs.markVersionIncompatible("com.example.gh", 0L, "v2.5.0")
        assertTrue(prefs.isVersionMarkedIncompatible("com.example.gh", 0L, "v2.5.0"))
        assertFalse(prefs.isVersionMarkedIncompatible("com.example.gh", 0L, "v2.6.0"))
        prefs.clearIncompatibleVersion("com.example.gh", 0L, "v2.5.0")
        assertFalse(prefs.isVersionMarkedIncompatible("com.example.gh", 0L, "v2.5.0"))

        val fullDownloadCount = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                fullDownloadCount.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("apk".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()
        val downloader = Downloader(client, client)
        val store = UpdateFailureStore(prefs = prefs)
        val bridge = FakeShizukuBridge(ready = true) { true }
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = bridge
        )
        val runner = ShizukuAutoUpdateRunner(
            storageBaseDir = tempFolder.newFolder("predownload_block"),
            prefs = prefs,
            downloader = downloader,
            apkMirrorResolver = ApkMirrorResolver(client = client, minDelayMs = 0L),
            installer = installer,
            notification = NoOpNotifier(),
            failureStore = store,
            preDownloadRangeProbeOverride = {
                RemoteApkMetadata(
                    packageName = "com.example.gh",
                    minSdkVersion = 36,
                    targetSdkVersion = 36,
                    bundledAbis = setOf("arm64-v8a")
                )
            },
            deviceSdkIntProvider = { 34 },
            deviceSupportedAbisProvider = { listOf("arm64-v8a") }
        )

        val update = AppUpdate(
            id = 901,
            name = "Future App",
            packageName = "com.example.gh",
            version = "v9.0.0",
            oldVersion = "v8.0.0",
            versionCode = 0L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/org/future/releases/download/v9.0.0/app.apk")
        )
        val summary = runner.execute(listOf(update))
        assertTrue(summary.updatedPackages.isEmpty())
        assertEquals("Incompatible APK must not be downloaded after pre-download probe", 0, fullDownloadCount.get())
        assertTrue(prefs.isVersionMarkedIncompatible("com.example.gh", 0L, "v9.0.0"))
        assertTrue(store.failedUpdatesFlow.value.containsKey("com.example.gh"))
    }

    @Test
    fun `#26 ShizukuAutoUpdateRunner prefetches next APK while current app installs and preserves deterministic order`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useShizukuInstaller.put(true)
            autoInstallUpdates.put(true)
        }
        val app1InstallEntered = CountDownLatch(1)
        val app2DownloadReachedDuringApp1Install = CountDownLatch(1)
        val installedOrder = mutableListOf<String>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val path = chain.request().url.encodedPath
                if (path == "/2.apk") {
                    // Signal that app2 download started while app1 install is still running!
                    app2DownloadReachedDuringApp1Install.countDown()
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("fake-apk-$path".toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()
        val downloader = Downloader(client, client)
        val bridge = FakeShizukuBridge(ready = true) { pkg ->
            if (pkg == "org.pipe.one") {
                app1InstallEntered.countDown()
                assertTrue(
                    "Producer must prefetch app 2 while app 1 is installing",
                    app2DownloadReachedDuringApp1Install.await(3, TimeUnit.SECONDS)
                )
            }
            installedOrder += pkg
            true
        }
        val installer = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = prefs,
            shizukuBridgeOverride = bridge
        )
        val runner = ShizukuAutoUpdateRunner(
            storageBaseDir = tempFolder.newFolder("prefetch_pipeline"),
            prefs = prefs,
            downloader = downloader,
            apkMirrorResolver = ApkMirrorResolver(client = client, minDelayMs = 0L),
            installer = installer,
            notification = NoOpNotifier(),
            maxPrefetchAhead = 2,
            preDownloadRangeProbeOverride = { null }
        )

        val updates = listOf(
            AppUpdate("One", "org.pipe.one", "2.0", "1.0", 2L, 1L, GitHubSource, Link.Url("https://releases.example.org/1.apk"), id = 701),
            AppUpdate("Two", "org.pipe.two", "2.0", "1.0", 2L, 1L, GitHubSource, Link.Url("https://releases.example.org/2.apk"), id = 702),
            AppUpdate("Three", "org.pipe.three", "2.0", "1.0", 2L, 1L, GitHubSource, Link.Url("https://releases.example.org/3.apk"), id = 703)
        )
        val summary = runner.execute(updates)
        assertEquals(listOf("org.pipe.one", "org.pipe.two", "org.pipe.three"), summary.updatedPackages)
        assertEquals(listOf("org.pipe.one", "org.pipe.two", "org.pipe.three"), installedOrder)
    }

    private class FakeShizukuBridge(
        private val ready: Boolean,
        private val installHandler: (String) -> Boolean
    ) : ShizukuBridge {
        override fun isPackageInstalled(): Boolean = ready
        override fun pingBinder(): Boolean = ready
        override fun isPermissionGranted(): Boolean = ready
        override fun requestPermission(requestCode: Int) {}
        override fun observeEvents(onPermissionResult: (Boolean) -> Unit, onBinderChanged: () -> Unit): () -> Unit = {}
        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean = ready
        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean = installHandler(packageName)
    }

    private class NoOpNotifier : AutoUpdateNotifier {
        override fun showUpdateNotification(num: Int) {}
        override fun showAutoUpdateSummaryNotification(
            updatedAppNames: List<String>,
            manualRequiredAppNames: List<String>
        ) {}
        override fun showAutoUpdateAbortedNotification(reason: AutoUpdateAbortReason) {}
    }

    private fun buildBinaryManifestWithSdk(
        packageName: String,
        minSdk: Int,
        targetSdk: Int
    ): ByteArray {
        val strings = listOf("manifest", "package", packageName, "uses-sdk", "minSdkVersion", "targetSdkVersion")
        val stringData = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((idx, s) in strings.withIndex()) {
            offsets[idx] = stringData.size()
            stringData.write(s.length and 0xFF)
            stringData.write((s.length ushr 8) and 0xFF)
            for (ch in s) {
                stringData.write(ch.code and 0xFF)
                stringData.write((ch.code ushr 8) and 0xFF)
            }
            stringData.write(0)
            stringData.write(0)
        }
        while (stringData.size() % 4 != 0) stringData.write(0)

        val spHeaderSize = 28
        val spOffsetsSize = strings.size * 4
        val spStringsStart = spHeaderSize + spOffsetsSize
        val spChunkSize = spStringsStart + stringData.size()
        val spBuf = ByteBuffer.allocate(spChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001)
            putShort(spHeaderSize.toShort())
            putInt(spChunkSize)
            putInt(strings.size)
            putInt(0)
            putInt(0)
            putInt(spStringsStart)
            putInt(0)
            for (off in offsets) putInt(off)
            put(stringData.toByteArray())
        }.array()

        val manifestElemSize = 36 + 20
        val manifestElem = ByteBuffer.allocate(manifestElemSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102)
            putShort(16)
            putInt(manifestElemSize)
            putInt(1); putInt(-1); putInt(-1)
            putInt(0) // "manifest"
            putShort(20); putShort(20); putShort(1); putShort(0); putShort(0); putShort(0)
            putInt(-1); putInt(1); putInt(2); putShort(8); put(0); put(0x03); putInt(2)
        }.array()

        val usesSdkElemSize = 36 + 40
        val usesSdkElem = ByteBuffer.allocate(usesSdkElemSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102)
            putShort(16)
            putInt(usesSdkElemSize)
            putInt(2); putInt(-1); putInt(-1)
            putInt(3) // "uses-sdk"
            putShort(20); putShort(20); putShort(2); putShort(0); putShort(0); putShort(0)
            // minSdkVersion (TYPE_INT_DEC = 0x10)
            putInt(-1); putInt(4); putInt(-1); putShort(8); put(0); put(0x10); putInt(minSdk)
            // targetSdkVersion (TYPE_INT_DEC = 0x10)
            putInt(-1); putInt(5); putInt(-1); putShort(8); put(0); put(0x10); putInt(targetSdk)
        }.array()

        val totalSize = 8 + spBuf.size + manifestElem.size + usesSdkElem.size
        return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003)
            putShort(8)
            putInt(totalSize)
            put(spBuf)
            put(manifestElem)
            put(usesSdkElem)
        }.array()
    }
}
