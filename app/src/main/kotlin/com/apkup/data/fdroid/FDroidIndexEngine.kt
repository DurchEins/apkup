package com.apkup.data.fdroid

import com.apkup.data.izzy.IzzyAppInfo
import com.apkup.data.izzy.IzzyIndexResponse
import com.apkup.data.izzy.IzzyPackageInfo
import com.apkup.data.izzy.IzzyRepoInfo
import com.apkup.data.izzy.sanitized
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.Locale
import java.util.jar.JarEntry
import java.util.jar.JarFile

/**
 * Cryptographic JAR signature verifier (`entry.jar` / `index-v1.jar`) and low-memory streaming
 * `JsonReader` index parser for F-Droid V2 & V1 repositories (`F-02`, `F-23b`, `CRIT-02`, `HIGH-12`).
 */
object FDroidIndexEngine {

    private const val MAX_JAR_ENTRIES = 64
    private const val MAX_ENTRY_JAR_BYTES = 4 * 1024 * 1024L // 4 MB cap for entry.jar
    private const val MAX_ENTRY_JSON_BYTES = 2 * 1024 * 1024L // 2 MB cap for entry.json
    private const val MAX_INDEX_JSON_BYTES = 256L * 1024L * 1024L // 256 MB cap for index-v1/v2.json

    data class VerifiedJarPayload<T>(
        val payload: T,
        val signerSha256Fingerprint: String
    )

    data class V2DiffPatchResult(
        val index: IzzyIndexResponse,
        val baseSha256: String,
        val outputSha256: String
    )

    data class ParsedIndexWithSha256(
        val index: IzzyIndexResponse,
        val sha256: String
    )

    /**
     * Copies a JAR stream to a bounded temp file and verifies [targetEntryName] via `JarFile(..., true)`.
     * Using `JarFile` instead of `JarInputStream` is required because F-Droid servers (e.g. IzzyOnDroid)
     * often place `entry.json` before `META-INF/MANIFEST.MF` inside `entry.jar`, which causes sequential
     * `JarInputStream` to report `entry.certificates == null` despite valid cryptographic JAR signatures.
     */
    private inline fun verifyAndReadSignedJarEntry(
        jarStream: InputStream,
        jarName: String,
        targetEntryName: String,
        expectedCertSha256: String,
        allowUnpinnedCert: Boolean,
        maxJarBytes: Long,
        maxTargetBytes: Long,
        tempJarFile: File,
        crossinline consumeTarget: (InputStream) -> Unit
    ): String {
        try {
            val expectedNorm = FDroidRepoConfig.normalizeFingerprint(expectedCertSha256)
            if (!FDroidRepoConfig.isValidSha256Fingerprint(expectedNorm) && !(allowUnpinnedCert && expectedNorm.isEmpty())) {
                throw SecurityException("Invalid expected F-Droid repository fingerprint")
            }

            val buffer = ByteArray(16_384)
            var jarTotal = 0L
            FileOutputStream(tempJarFile).use { out ->
                var r = jarStream.read(buffer)
                while (r != -1) {
                    jarTotal += r
                    if (jarTotal > maxJarBytes) {
                        throw IOException("$jarName exceeds maximum allowed size ($maxJarBytes bytes)")
                    }
                    out.write(buffer, 0, r)
                    r = jarStream.read(buffer)
                }
                out.flush()
            }

            var verifiedFp: String? = null
            JarFile(tempJarFile, true).use { jarFile ->
                var entryCount = 0
                val entries = jarFile.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    entryCount++
                    if (entryCount > MAX_JAR_ENTRIES) {
                        throw SecurityException("Too many entries inside $jarName ($entryCount)")
                    }
                    if (entry.name == targetEntryName) {
                        if (verifiedFp != null) {
                            throw SecurityException("Duplicate $targetEntryName inside $jarName")
                        }
                        jarFile.getInputStream(entry).use { entryIn ->
                            consumeTarget(entryIn)
                        }
                        val fp = extractEntryCertSha256(entry)
                            ?: throw SecurityException("$jarName entry '$targetEntryName' is unsigned")
                        if (expectedNorm.isNotEmpty() && !constantTimeEquals(fp, expectedNorm)) {
                            throw SecurityException(
                                "F-Droid $jarName certificate mismatch: expected $expectedNorm, got $fp"
                            )
                        }
                        verifiedFp = fp
                    } else {
                        // Drain remaining entries completely so JarVerifier validates all manifest digests
                        jarFile.getInputStream(entry).use { auxIn ->
                            var auxTotal = 0L
                            var r = auxIn.read(buffer)
                            while (r != -1) {
                                auxTotal += r
                                if (auxTotal > MAX_ENTRY_JSON_BYTES) {
                                    throw IOException("Unexpectedly large auxiliary entry in $jarName: ${entry.name}")
                                }
                                r = auxIn.read(buffer)
                            }
                        }
                    }
                }
            }

            return verifiedFp ?: throw IOException("$targetEntryName not found inside $jarName")
        } finally {
            runCatching { if (tempJarFile.exists()) tempJarFile.delete() }
        }
    }

    /**
     * Extracts `entry.json` from a signed `entry.jar` stream, validates all JAR entry cryptographic
     * digests via `JarFile`, and verifies the signing X.509 certificate's SHA-256 fingerprint
     * against [expectedCertSha256] (or allows unpinned TOFU capture when [allowUnpinnedCert] is true).
     */
    fun verifyAndExtractEntryJson(
        jarStream: InputStream,
        expectedCertSha256: String,
        gson: Gson,
        allowUnpinnedCert: Boolean = false,
        tempDir: File? = null
    ): VerifiedJarPayload<FDroidV2Entry> {
        val dir = tempDir?.apply { mkdirs() }
        val tempJar = File.createTempFile("fdroid_entry_", ".jar", dir)
        var extractedBytes: ByteArray? = null

        val verifiedCertFp = verifyAndReadSignedJarEntry(
            jarStream = jarStream,
            jarName = "entry.jar",
            targetEntryName = "entry.json",
            expectedCertSha256 = expectedCertSha256,
            allowUnpinnedCert = allowUnpinnedCert,
            maxJarBytes = MAX_ENTRY_JAR_BYTES,
            maxTargetBytes = MAX_ENTRY_JSON_BYTES,
            tempJarFile = tempJar
        ) { entryIn ->
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            var r = entryIn.read(buf)
            while (r != -1) {
                total += r
                if (total > MAX_ENTRY_JSON_BYTES) {
                    throw IOException("entry.json exceeds maximum allowed size ($MAX_ENTRY_JSON_BYTES bytes)")
                }
                baos.write(buf, 0, r)
                r = entryIn.read(buf)
            }
            extractedBytes = baos.toByteArray()
        }

        val jsonBytes = extractedBytes ?: throw IOException("entry.json not found inside entry.jar")
        val parsed = InputStreamReader(jsonBytes.inputStream(), Charsets.UTF_8).use { reader ->
            gson.fromJson(reader, FDroidV2Entry::class.java)
        } ?: throw IOException("Malformed entry.json inside verified entry.jar")

        return VerifiedJarPayload(parsed, verifiedCertFp)
    }

    /**
     * Extracts `index-v1.json` from a signed `index-v1.jar` stream to [targetFile] atomically,
     * verifying the JAR cryptographic signature against [expectedCertSha256] BEFORE committing [targetFile].
     */
    fun verifyAndExtractV1IndexJarToFile(
        jarStream: InputStream,
        expectedCertSha256: String,
        targetFile: File,
        allowUnpinnedCert: Boolean = false
    ): String {
        val parentDir = targetFile.parentFile?.apply { mkdirs() }
        val tempFile = File.createTempFile("${targetFile.name}_", ".tmp", parentDir)
        val tempJar = File.createTempFile("${targetFile.name}_", ".jar.tmp", parentDir)

        try {
            val verifiedFp = verifyAndReadSignedJarEntry(
                jarStream = jarStream,
                jarName = "index-v1.jar",
                targetEntryName = "index-v1.json",
                expectedCertSha256 = expectedCertSha256,
                allowUnpinnedCert = allowUnpinnedCert,
                maxJarBytes = MAX_INDEX_JSON_BYTES,
                maxTargetBytes = MAX_INDEX_JSON_BYTES,
                tempJarFile = tempJar
            ) { entryIn ->
                val buffer = ByteArray(16_384)
                var total = 0L
                FileOutputStream(tempFile).use { out ->
                    var r = entryIn.read(buffer)
                    while (r != -1) {
                        total += r
                        if (total > MAX_INDEX_JSON_BYTES) {
                            throw IOException("index-v1.json exceeds maximum allowed size")
                        }
                        out.write(buffer, 0, r)
                        r = entryIn.read(buffer)
                    }
                    out.flush()
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            return verifiedFp
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
            runCatching { if (tempJar.exists()) tempJar.delete() }
        }
    }

    /**
     * Streams `index-v2.json` via Gson [JsonReader], materializing ONLY packages present in
     * [installedPackages] (when non-null) so 90+ MB repositories like official `f-droid.org` parse
     * in `< 2 MB` heap without `OutOfMemoryError` (`HIGH-12`).
     */
    fun streamParseV2IndexFile(
        file: File,
        installedPackages: Set<String>?,
        gson: Gson,
        preferredLocale: Locale = Locale.getDefault()
    ): IzzyIndexResponse = streamParseV2IndexInternal(
        file = file,
        installedPackages = installedPackages,
        gson = gson,
        preferredLocale = preferredLocale,
        digest = null
    )

    /**
     * Single-pass streaming parser for `index-v2.json` that simultaneously computes the full-file
     * SHA-256 digest via [DigestInputStream] (including draining any trailing bytes after the root
     * `}` up to EOF) so callers avoid a second full disk read.
     */
    fun streamParseV2IndexFileWithSha256(
        file: File,
        installedPackages: Set<String>?,
        gson: Gson,
        preferredLocale: Locale = Locale.getDefault()
    ): ParsedIndexWithSha256 {
        val digest = MessageDigest.getInstance("SHA-256")
        val index = streamParseV2IndexInternal(
            file = file,
            installedPackages = installedPackages,
            gson = gson,
            preferredLocale = preferredLocale,
            digest = digest
        )
        val sha256 = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        return ParsedIndexWithSha256(index = index, sha256 = sha256)
    }

    private fun streamParseV2IndexInternal(
        file: File,
        installedPackages: Set<String>?,
        gson: Gson,
        preferredLocale: Locale,
        digest: MessageDigest?
    ): IzzyIndexResponse {
        val bufferedIn = FileInputStream(file).buffered(32_768)
        val streamIn: InputStream = if (digest != null) DigestInputStream(bufferedIn, digest) else bufferedIn
        streamIn.use { input ->
            InputStreamReader(input, Charsets.UTF_8).use { isr ->
                JsonReader(isr).use { reader ->
                    var repoMeta: FDroidV2RepoMetadata? = null
                    val matchedPackages = HashMap<String, FDroidV2PackageEntry>()

                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "repo" -> {
                                if (reader.peek() == JsonToken.NULL) {
                                    reader.nextNull()
                                } else {
                                    val repoElem = JsonParser.parseReader(reader)
                                    if (repoElem != null && !repoElem.isJsonNull) {
                                        repoMeta = runCatching {
                                            gson.fromJson(repoElem, FDroidV2RepoMetadata::class.java)
                                        }.getOrNull()
                                    }
                                }
                            }
                            "packages" -> {
                                if (reader.peek() == JsonToken.NULL) {
                                    reader.nextNull()
                                } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        val pkgName = reader.nextName()
                                        if (installedPackages != null && pkgName !in installedPackages) {
                                            reader.skipValue()
                                        } else if (reader.peek() == JsonToken.NULL) {
                                            reader.nextNull()
                                        } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                            readV2PackageEntry(reader, gson)?.let { entry ->
                                                matchedPackages[pkgName] = entry
                                            }
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()

                    if (digest != null) {
                        // Drain any trailing bytes (e.g., whitespace/newline or tampered bytes after root '}')
                        // so the computed SHA-256 covers the entire file up to EOF.
                        val drainBuffer = ByteArray(8_192)
                        while (input.read(drainBuffer) != -1) {
                            // DigestInputStream updates digest automatically
                        }
                    }

                    return FDroidV2Index(
                        repo = repoMeta,
                        _packages = matchedPackages
                    ).toIzzyIndexResponse(preferredLocale)
                }
            }
        }
    }

    private fun parseV2PackageMetadata(elem: JsonElement?, gson: Gson): FDroidV2PackageMetadata? {
        if (elem == null || !elem.isJsonObject) return null
        val fast = runCatching { gson.fromJson(elem, FDroidV2PackageMetadata::class.java) }.getOrNull()
        if (fast != null) return fast

        val obj = elem.asJsonObject
        fun safeLong(key: String): Long =
            obj.get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() } ?: 0L

        fun safeString(key: String): String? =
            obj.get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asString }.getOrNull() }

        fun safeElement(key: String): JsonElement? =
            obj.get(key)?.takeIf { !it.isJsonNull }

        val categories: List<String?> = obj.get("categories")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { item ->
                item?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asString }.getOrNull() }
            }
            ?: emptyList()

        return FDroidV2PackageMetadata(
            added = safeLong("added"),
            lastUpdated = safeLong("lastUpdated"),
            name = safeElement("name"),
            summary = safeElement("summary"),
            description = safeElement("description"),
            categories = categories,
            sourceCode = safeString("sourceCode"),
            issueTracker = safeString("issueTracker"),
            webSite = safeString("webSite"),
            icon = safeElement("icon")
        )
    }

    private fun readV2PackageEntry(reader: JsonReader, gson: Gson): FDroidV2PackageEntry? {
        var metadata: FDroidV2PackageMetadata? = null
        val versions = LinkedHashMap<String, FDroidV2VersionEntry?>()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "metadata" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                    } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        val metaElem = runCatching { JsonParser.parseReader(reader) }.getOrNull()
                        metadata = parseV2PackageMetadata(metaElem, gson)
                    } else {
                        reader.skipValue()
                    }
                }
                "versions" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                    } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            val versionKey = reader.nextName()
                            if (reader.peek() == JsonToken.NULL) {
                                reader.nextNull()
                            } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                val verElem = runCatching { JsonParser.parseReader(reader) }.getOrNull()
                                val parsedVer = if (verElem != null && verElem.isJsonObject) {
                                    runCatching { gson.fromJson(verElem, FDroidV2VersionEntry::class.java) }.getOrNull()
                                } else {
                                    null
                                }
                                if (parsedVer != null) {
                                    versions[versionKey] = parsedVer
                                }
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endObject()
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (metadata == null && versions.isEmpty()) return null
        return FDroidV2PackageEntry(metadata = metadata, versions = versions)
    }

    private fun parseV2PackageObject(obj: JsonObject, gson: Gson): FDroidV2PackageEntry? {
        val metadata = parseV2PackageMetadata(obj.get("metadata"), gson)
        val versions = LinkedHashMap<String, FDroidV2VersionEntry?>()
        val versionsElem = obj.get("versions")
        if (versionsElem != null && versionsElem.isJsonObject) {
            for ((versionKey, verElem) in versionsElem.asJsonObject.entrySet()) {
                if (verElem != null && verElem.isJsonObject) {
                    val parsedVer = runCatching {
                        gson.fromJson(verElem, FDroidV2VersionEntry::class.java)
                    }.getOrNull()
                    if (parsedVer != null) {
                        versions[versionKey] = parsedVer
                    }
                }
            }
        }
        if (metadata == null && versions.isEmpty()) return null
        return FDroidV2PackageEntry(metadata = metadata, versions = versions)
    }

    /**
     * Streams `index-v1.json` via Gson [JsonReader], filtering only [installedPackages] when non-null.
     */
    fun streamParseV1IndexFile(
        file: File,
        installedPackages: Set<String>?,
        gson: Gson,
        preferredLocale: Locale = Locale.getDefault()
    ): IzzyIndexResponse = streamParseV1IndexInternal(
        file = file,
        installedPackages = installedPackages,
        gson = gson,
        digest = null,
        preferredLocale = preferredLocale
    )

    /**
     * Single-pass streaming parser for `index-v1.json` that simultaneously computes the full-file
     * SHA-256 digest via [DigestInputStream] (including draining any trailing bytes after the root
     * `}` up to EOF) so callers avoid a second full disk read.
     */
    fun streamParseV1IndexFileWithSha256(
        file: File,
        installedPackages: Set<String>?,
        gson: Gson,
        preferredLocale: Locale = Locale.getDefault()
    ): ParsedIndexWithSha256 {
        val digest = MessageDigest.getInstance("SHA-256")
        val index = streamParseV1IndexInternal(
            file = file,
            installedPackages = installedPackages,
            gson = gson,
            digest = digest,
            preferredLocale = preferredLocale
        )
        val sha256 = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        return ParsedIndexWithSha256(index = index, sha256 = sha256)
    }

    private fun streamParseV1IndexInternal(
        file: File,
        installedPackages: Set<String>?,
        gson: Gson,
        digest: MessageDigest?,
        preferredLocale: Locale
    ): IzzyIndexResponse {
        val bufferedIn = FileInputStream(file).buffered(32_768)
        val streamIn: InputStream = if (digest != null) DigestInputStream(bufferedIn, digest) else bufferedIn
        streamIn.use { input ->
            InputStreamReader(input, Charsets.UTF_8).use { isr ->
                JsonReader(isr).use { reader ->
                    var repoInfo: IzzyRepoInfo? = null
                    val apps = ArrayList<IzzyAppInfo>()
                    val packages = HashMap<String, List<IzzyPackageInfo>>()

                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "repo" -> {
                                if (reader.peek() == JsonToken.NULL) {
                                    reader.nextNull()
                                } else {
                                    val repoElem = JsonParser.parseReader(reader)
                                    if (repoElem != null && repoElem.isJsonObject) {
                                        repoInfo = runCatching {
                                            gson.fromJson(repoElem, IzzyRepoInfo::class.java)?.sanitized()
                                        }.getOrNull()
                                    }
                                }
                            }
                            "apps" -> {
                                if (reader.peek() == JsonToken.NULL) {
                                    reader.nextNull()
                                } else if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        readV1AppIfMatched(reader, installedPackages, preferredLocale)?.let(apps::add)
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            "packages" -> {
                                if (reader.peek() == JsonToken.NULL) {
                                    reader.nextNull()
                                } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        val pkgName = reader.nextName()
                                        if (installedPackages != null && pkgName !in installedPackages) {
                                            reader.skipValue()
                                        } else if (reader.peek() == JsonToken.NULL) {
                                            reader.nextNull()
                                        } else if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                            val list = ArrayList<IzzyPackageInfo>()
                                            reader.beginArray()
                                            while (reader.hasNext()) {
                                                val pkgElem = JsonParser.parseReader(reader)
                                                if (pkgElem != null && pkgElem.isJsonObject) {
                                                    runCatching {
                                                        gson.fromJson(pkgElem, IzzyPackageInfo::class.java)?.sanitized()
                                                    }.getOrNull()?.let(list::add)
                                                }
                                            }
                                            reader.endArray()
                                            if (list.isNotEmpty()) {
                                                packages[pkgName] = list
                                            }
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()

                    if (digest != null) {
                        // Drain any trailing bytes (e.g., whitespace/newline or tampered bytes after root '}')
                        // so the computed SHA-256 covers the entire file up to EOF.
                        val drainBuffer = ByteArray(8_192)
                        while (input.read(drainBuffer) != -1) {
                            // DigestInputStream updates digest automatically
                        }
                    }

                    return IzzyIndexResponse(
                        repo = repoInfo,
                        apps = apps,
                        packages = packages
                    )
                }
            }
        }
    }

    /**
     * Streams a single element of the F-Droid V1 `apps` array directly via [JsonReader] without
     * materializing a Gson DOM tree. Within `localized`, only the best locale-matched scalar
     * `whatsNew` string is retained while large fields (such as `description` or `phoneScreenshots`)
     * are skipped immediately via [JsonReader.skipValue]. Once a non-matching or blank `packageName`
     * is observed, all remaining fields in the object are skipped directly via [JsonReader.skipValue].
     */
    private fun readV1AppIfMatched(
        reader: JsonReader,
        installedPackages: Set<String>?,
        preferredLocale: Locale
    ): IzzyAppInfo? {
        when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                return null
            }
            JsonToken.BEGIN_OBJECT -> Unit
            else -> {
                reader.skipValue()
                return null
            }
        }

        var packageName: String? = null
        var name: String? = null
        var summary: String? = null
        var description: String? = null
        var icon: String? = null
        var authorName: String? = null
        var categories: List<String>? = null
        var source: String? = null
        var suggestedVersionCode: String? = null
        var whatsNew: String? = null
        var skipRemaining = false

        reader.beginObject()
        while (reader.hasNext()) {
            if (skipRemaining) {
                reader.nextName()
                reader.skipValue()
                continue
            }
            when (reader.nextName()) {
                "packageName" -> {
                    val rawPkg = readScalarAsString(reader)
                    packageName = rawPkg
                    val trimmedPkg = rawPkg?.trim().orEmpty()
                    if (trimmedPkg.isBlank() || (installedPackages != null && trimmedPkg !in installedPackages)) {
                        skipRemaining = true
                    }
                }
                "name" -> name = readScalarAsString(reader)
                "summary" -> summary = readScalarAsString(reader)
                "description" -> description = readScalarAsString(reader)
                "icon" -> icon = readScalarAsString(reader)
                "authorName" -> authorName = readScalarAsString(reader)
                "categories" -> categories = readStringList(reader)
                "sourceCode", "source" -> source = readScalarAsString(reader)
                "suggestedVersionCode" -> suggestedVersionCode = readScalarAsString(reader)
                "localized" -> whatsNew = readV1LocalizedWhatsNew(reader, preferredLocale)
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        val rawPkg = packageName ?: return null
        val trimmedPkg = rawPkg.trim()
        if (trimmedPkg.isBlank() || (installedPackages != null && trimmedPkg !in installedPackages)) {
            return null
        }

        return IzzyAppInfo(
            packageName = rawPkg,
            name = name.orEmpty(),
            summary = summary.orEmpty(),
            description = description.orEmpty(),
            icon = icon.orEmpty(),
            authorName = authorName.orEmpty(),
            categories = categories.orEmpty(),
            source = source,
            suggestedVersionCode = suggestedVersionCode,
            whatsNew = whatsNew
        ).sanitized()
    }

    /**
     * Selectively streams a V1 `localized` object and keeps only the single highest-priority
     * non-blank `whatsNew` scalar matching [preferredLocale] (exact tag, language prefix,
     * `en-US`, `en`, or first available non-empty entry). All other localized keys are skipped
     * immediately via [JsonReader.skipValue].
     */
    private fun readV1LocalizedWhatsNew(
        reader: JsonReader,
        preferredLocale: Locale
    ): String? {
        when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                return null
            }
            JsonToken.BEGIN_OBJECT -> Unit
            else -> {
                reader.skipValue()
                return null
            }
        }

        val preferredLang = preferredLocale.language.lowercase(Locale.ROOT)
        val preferredTag = preferredLocale.toLanguageTag()
        var bestWhatsNew: String? = null
        var bestPriority = Int.MAX_VALUE

        reader.beginObject()
        while (reader.hasNext()) {
            val localeKey = reader.nextName()
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue()
                continue
            }
            val priority = v1LocaleMatchPriority(localeKey, preferredTag, preferredLang)
            if (priority >= bestPriority) {
                reader.skipValue()
                continue
            }

            var candidateWhatsNew: String? = null
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "whatsNew") {
                    val value = readScalarAsString(reader)?.trim()
                    if (!value.isNullOrEmpty()) {
                        candidateWhatsNew = value
                    }
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()

            if (candidateWhatsNew != null) {
                bestWhatsNew = candidateWhatsNew
                bestPriority = priority
            }
        }
        reader.endObject()
        return bestWhatsNew
    }

    private fun v1LocaleMatchPriority(
        localeKey: String,
        preferredTag: String,
        preferredLang: String
    ): Int {
        if (preferredTag.isNotBlank() && localeKey.equals(preferredTag, ignoreCase = true)) {
            return 0
        }
        if (preferredLang.isNotEmpty() && (
                localeKey.equals(preferredLang, ignoreCase = true) ||
                    localeKey.startsWith("$preferredLang-", ignoreCase = true) ||
                    localeKey.startsWith("${preferredLang}_", ignoreCase = true)
                )
        ) {
            return 1
        }
        if (localeKey == "en-US") return 2
        if (localeKey == "en") return 3
        return 4
    }

    private fun readScalarAsString(reader: JsonReader): String? = when (reader.peek()) {
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
        JsonToken.BOOLEAN -> reader.nextBoolean().toString()
        else -> {
            reader.skipValue()
            null
        }
    }

    private fun readStringList(reader: JsonReader): List<String>? = when (reader.peek()) {
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        JsonToken.BEGIN_ARRAY -> {
            val result = ArrayList<String>()
            reader.beginArray()
            while (reader.hasNext()) {
                readScalarAsString(reader)?.let(result::add)
            }
            reader.endArray()
            result
        }
        else -> {
            reader.skipValue()
            null
        }
    }

    /**
     * Streams `index-v2.json` alongside an RFC 7396 JSON Merge Patch [diffFile] into [outputFile],
     * computing SHA-256 digests of both the base input file and the patched output file inline and
     * extracting [installedPackages] in a single pass. Untouched entries in `packages` not matching
     * [installedPackages] are copied token-by-token via [copyJsonValue] in O(1) memory.
     */
    fun streamApplyV2DiffPatch(
        baseIndexFile: File,
        diffFile: File,
        outputFile: File,
        gson: Gson,
        installedPackages: Set<String>? = null,
        preferredLocale: Locale = Locale.getDefault()
    ): V2DiffPatchResult {
        val diffRootElement = FileInputStream(diffFile).buffered(16_384).use { fin ->
            InputStreamReader(fin, Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        if (diffRootElement == null || !diffRootElement.isJsonObject) {
            throw IOException("Invalid F-Droid V2 diff JSON root")
        }
        val diffRoot = diffRootElement.asJsonObject
        outputFile.parentFile?.mkdirs()

        val baseDigest = MessageDigest.getInstance("SHA-256")
        val outputDigest = MessageDigest.getInstance("SHA-256")
        var repoMeta: FDroidV2RepoMetadata? = null
        val matchedPackages = HashMap<String, FDroidV2PackageEntry>()

        fun captureMatchedPackage(pkgName: String, elem: JsonElement) {
            if ((installedPackages == null || pkgName in installedPackages) && elem.isJsonObject) {
                parseV2PackageObject(elem.asJsonObject, gson)?.let { matchedPackages[pkgName] = it }
            }
        }

        fun captureRepoMetadata(elem: JsonElement) {
            if (!elem.isJsonNull) {
                repoMeta = runCatching {
                    gson.fromJson(elem, FDroidV2RepoMetadata::class.java)
                }.getOrNull()
            }
        }

        DigestInputStream(FileInputStream(baseIndexFile).buffered(32_768), baseDigest).use { digestIn ->
            InputStreamReader(digestIn, Charsets.UTF_8).use { isr ->
                JsonReader(isr).use { reader ->
                    DigestOutputStream(FileOutputStream(outputFile), outputDigest).use { digestOut ->
                        BufferedWriter(OutputStreamWriter(digestOut, Charsets.UTF_8), 32_768).use { bw ->
                            JsonWriter(bw).use { writer ->
                                val handledTopKeys = HashSet<String>()
                                reader.beginObject()
                                writer.beginObject()
                                while (reader.hasNext()) {
                                    val key = reader.nextName()
                                    handledTopKeys.add(key)
                                    val patchVal = diffRoot.get(key)
                                    when {
                                        patchVal != null && patchVal.isJsonNull -> {
                                            reader.skipValue()
                                            if (key == "repo") repoMeta = null
                                            if (key == "packages") matchedPackages.clear()
                                        }
                                        key == "repo" -> {
                                            val baseVal = JsonParser.parseReader(reader)
                                            val resolved = if (patchVal == null) {
                                                baseVal
                                            } else {
                                                applyJsonMergePatch(baseVal, patchVal)
                                            }
                                            if (resolved != null) {
                                                writer.name("repo")
                                                writeJsonElement(resolved, writer)
                                                captureRepoMetadata(resolved)
                                            }
                                        }
                                        key == "packages" && reader.peek() == JsonToken.BEGIN_OBJECT &&
                                            (patchVal == null || patchVal.isJsonObject) -> {
                                            val diffPackages = patchVal?.asJsonObject
                                            val handledPackages = HashSet<String>()
                                            writer.name("packages")
                                            writer.beginObject()
                                            reader.beginObject()
                                            while (reader.hasNext()) {
                                                val pkgName = reader.nextName()
                                                handledPackages.add(pkgName)
                                                val pkgPatch = diffPackages?.get(pkgName)
                                                when {
                                                    pkgPatch == null -> {
                                                        if (installedPackages == null || pkgName in installedPackages) {
                                                            val elem = JsonParser.parseReader(reader)
                                                            writer.name(pkgName)
                                                            writeJsonElement(elem, writer)
                                                            captureMatchedPackage(pkgName, elem)
                                                        } else {
                                                            writer.name(pkgName)
                                                            copyJsonValue(reader, writer)
                                                        }
                                                    }
                                                    pkgPatch.isJsonNull -> {
                                                        reader.skipValue()
                                                    }
                                                    else -> {
                                                        val basePkg = JsonParser.parseReader(reader)
                                                        val mergedPkg = applyJsonMergePatch(basePkg, pkgPatch)
                                                        if (mergedPkg != null) {
                                                            writer.name(pkgName)
                                                            writeJsonElement(mergedPkg, writer)
                                                            captureMatchedPackage(pkgName, mergedPkg)
                                                        }
                                                    }
                                                }
                                            }
                                            reader.endObject()
                                            if (diffPackages != null) {
                                                for ((pkgName, pkgPatch) in diffPackages.entrySet()) {
                                                    if (pkgName !in handledPackages && !pkgPatch.isJsonNull) {
                                                        val cleanNew = applyJsonMergePatch(null, pkgPatch)
                                                        if (cleanNew != null) {
                                                            writer.name(pkgName)
                                                            writeJsonElement(cleanNew, writer)
                                                            captureMatchedPackage(pkgName, cleanNew)
                                                        }
                                                    }
                                                }
                                            }
                                            writer.endObject()
                                        }
                                        patchVal == null -> {
                                            writer.name(key)
                                            copyJsonValue(reader, writer)
                                        }
                                        else -> {
                                            val baseVal = JsonParser.parseReader(reader)
                                            val merged = applyJsonMergePatch(baseVal, patchVal)
                                            if (merged != null) {
                                                writer.name(key)
                                                writeJsonElement(merged, writer)
                                                if (key == "packages" && merged.isJsonObject) {
                                                    for ((pkgName, pkgElem) in merged.asJsonObject.entrySet()) {
                                                        captureMatchedPackage(pkgName, pkgElem)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                reader.endObject()

                                for ((key, patchVal) in diffRoot.entrySet()) {
                                    if (key !in handledTopKeys && !patchVal.isJsonNull) {
                                        val cleanNew = applyJsonMergePatch(null, patchVal)
                                        if (cleanNew != null) {
                                            writer.name(key)
                                            writeJsonElement(cleanNew, writer)
                                            if (key == "repo") {
                                                captureRepoMetadata(cleanNew)
                                            } else if (key == "packages" && cleanNew.isJsonObject) {
                                                for ((pkgName, pkgElem) in cleanNew.asJsonObject.entrySet()) {
                                                    captureMatchedPackage(pkgName, pkgElem)
                                                }
                                            }
                                        }
                                    }
                                }
                                writer.endObject()
                                writer.flush()
                            }
                        }
                    }

                    // Drain any trailing bytes (e.g., whitespace/newline after root '}') so baseSha256 covers the full file
                    val drainBuffer = ByteArray(8_192)
                    while (digestIn.read(drainBuffer) != -1) {
                        // DigestInputStream updates baseDigest automatically
                    }
                }
            }
        }

        val baseSha256 = baseDigest.digest().joinToString("") { "%02x".format(it) }
        val outputSha256 = outputDigest.digest().joinToString("") { "%02x".format(it) }
        val indexResponse = FDroidV2Index(
            repo = repoMeta,
            _packages = matchedPackages
        ).toIzzyIndexResponse(preferredLocale)
        return V2DiffPatchResult(
            index = indexResponse,
            baseSha256 = baseSha256,
            outputSha256 = outputSha256
        )
    }

    private fun writeJsonElement(element: JsonElement, writer: JsonWriter) {
        when {
            element.isJsonNull -> writer.nullValue()
            element.isJsonPrimitive -> {
                val prim = element.asJsonPrimitive
                when {
                    prim.isBoolean -> writer.value(prim.asBoolean)
                    prim.isNumber -> writer.jsonValue(prim.asString)
                    else -> writer.value(prim.asString)
                }
            }
            element.isJsonArray -> {
                writer.beginArray()
                for (item in element.asJsonArray) {
                    writeJsonElement(item, writer)
                }
                writer.endArray()
            }
            element.isJsonObject -> {
                writer.beginObject()
                for ((k, v) in element.asJsonObject.entrySet()) {
                    writer.name(k)
                    writeJsonElement(v, writer)
                }
                writer.endObject()
            }
        }
    }

    internal fun applyJsonMergePatch(target: JsonElement?, patch: JsonElement): JsonElement? {
        if (patch.isJsonNull) return null
        if (!patch.isJsonObject) return patch
        val patchObj = patch.asJsonObject
        val result = JsonObject()
        val targetObj = if (target != null && target.isJsonObject) target.asJsonObject else null
        if (targetObj != null) {
            for ((key, value) in targetObj.entrySet()) {
                if (!patchObj.has(key)) {
                    result.add(key, value)
                }
            }
        }
        for ((key, patchValue) in patchObj.entrySet()) {
            if (patchValue.isJsonNull) continue
            val existingValue = targetObj?.get(key)
            val merged = applyJsonMergePatch(existingValue, patchValue)
            if (merged != null) {
                result.add(key, merged)
            }
        }
        return result
    }

    private fun copyJsonValue(reader: JsonReader, writer: JsonWriter) {
        when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                writer.beginObject()
                while (reader.hasNext()) {
                    writer.name(reader.nextName())
                    copyJsonValue(reader, writer)
                }
                reader.endObject()
                writer.endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                writer.beginArray()
                while (reader.hasNext()) {
                    copyJsonValue(reader, writer)
                }
                reader.endArray()
                writer.endArray()
            }
            JsonToken.STRING -> writer.value(reader.nextString())
            JsonToken.NUMBER -> writer.jsonValue(reader.nextString())
            JsonToken.BOOLEAN -> writer.value(reader.nextBoolean())
            JsonToken.NULL -> {
                reader.nextNull()
                writer.nullValue()
            }
            else -> reader.skipValue()
        }
    }

    private fun extractEntryCertSha256(entry: JarEntry): String? {
        val certs: Array<Certificate> = entry.certificates ?: return null
        val leaf = certs.firstOrNull() ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
        return digest.joinToString("") { "%02X".format(it) }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(
            a.uppercase(Locale.ROOT).toByteArray(Charsets.US_ASCII),
            b.uppercase(Locale.ROOT).toByteArray(Charsets.US_ASCII)
        )
}
