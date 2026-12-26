import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.io.StringReader
import java.util.Properties
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import groovy.json.JsonOutput

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = "com.apkup"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    val versionPropsText = providers.fileContents(
        rootProject.layout.projectDirectory.file("version.properties")
    ).asText.get()
    val versionProps = Properties().apply { load(StringReader(versionPropsText)) }
    val versionMajor = versionProps.getProperty("VERSION_MAJOR")?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        ?: throw GradleException("VERSION_MAJOR must be a non-negative integer in version.properties")
    val versionMinor = versionProps.getProperty("VERSION_MINOR")?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        ?: throw GradleException("VERSION_MINOR must be a non-negative integer in version.properties")
    val versionPatch = versionProps.getProperty("VERSION_PATCH")?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        ?: throw GradleException("VERSION_PATCH must be a non-negative integer in version.properties")
    val versionPreRelease = versionProps.getProperty("VERSION_PRE_RELEASE")?.trim().orEmpty()
    val baseVersionCode = versionProps.getProperty("VERSION_CODE")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        ?: throw GradleException("VERSION_CODE must be a positive integer in version.properties")

    val buildNumber = providers.environmentVariable("BUILD_NUMBER").orNull.orEmpty().trim()
    val parsedBuildNumber = buildNumber.takeIf { it.isNotEmpty() }?.let { raw ->
        raw.toIntOrNull()?.takeIf { it > 0 }
            ?: throw GradleException("BUILD_NUMBER must be a positive integer, got: '$raw'")
    }
    val effectiveVersionCode = parsedBuildNumber ?: baseVersionCode

    val shortGitHash = runCatching {
        val gitHashExec = providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
            isIgnoreExitValue = true
        }
        gitHashExec.result.zip(gitHashExec.standardOutput.asText) { res, out ->
            if (res.exitValue == 0) out.trim().ifEmpty { "nogit" } else "nogit"
        }.getOrElse("nogit")
    }.getOrDefault("nogit")

    val semVerCore = "$versionMajor.$versionMinor.$versionPatch"
    val semVerPreRelease = if (versionPreRelease.isNotEmpty()) "-$versionPreRelease" else ""
    val semVerVersionName = "$semVerCore$semVerPreRelease+$effectiveVersionCode.$shortGitHash"
    val buildTag = providers.environmentVariable("BUILD_TAG").orNull.orEmpty().trim()

    defaultConfig {
        applicationId = "com.apkup" + buildTag
        minSdk = 29
        targetSdk = 37
        versionCode = effectiveVersionCode
        versionName = semVerVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            var configured = false

            // 1. Prefer environment variables (used in CI; immune to Properties backslash corruption)
            val envKsPath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull?.trim().orEmpty()
            if (envKsPath.isNotEmpty()) {
                val envKsFile = File(envKsPath)
                val envStorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull.orEmpty()
                val envKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull?.trim().orEmpty()
                val envKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull.orEmpty()
                if (envKsFile.isFile && envStorePassword.isNotEmpty() && envKeyAlias.isNotEmpty() && envKeyPassword.isNotEmpty()) {
                    storeFile = envKsFile
                    storePassword = envStorePassword
                    keyAlias = envKeyAlias
                    keyPassword = envKeyPassword
                    configured = true
                } else {
                    throw GradleException(
                        "ANDROID_KEYSTORE_PATH was set ('$envKsPath'), but keystore file or credentials are incomplete/missing."
                    )
                }
            }

            // 2. Fallback to root local.properties for local developer builds
            if (!configured) {
                try {
                    val propText = providers.fileContents(
                        rootProject.layout.projectDirectory.file("local.properties")
                    ).asText.orNull
                    if (propText != null) {
                        val props = Properties()
                        props.load(StringReader(propText))
                        val ksPath = props.getProperty("keystore.file")?.trim()
                        if (!ksPath.isNullOrEmpty()) {
                            val ksFile = File(ksPath)
                            val resolvedFile = when {
                                ksFile.isAbsolute && ksFile.isFile -> ksFile
                                rootProject.layout.projectDirectory.file(ksPath).asFile.isFile ->
                                    rootProject.layout.projectDirectory.file(ksPath).asFile
                                layout.projectDirectory.file(ksPath).asFile.isFile ->
                                    layout.projectDirectory.file(ksPath).asFile
                                rootProject.layout.projectDirectory.file("app/$ksPath").asFile.isFile ->
                                    rootProject.layout.projectDirectory.file("app/$ksPath").asFile
                                else -> null
                            }
                            val ksPass = props.getProperty("keystore.password")
                            val ksAlias = props.getProperty("keystore.keyalias")?.trim()
                            val keyPass = props.getProperty("keystore.keypassword")
                            if (resolvedFile != null && !ksPass.isNullOrEmpty() && !ksAlias.isNullOrEmpty() && !keyPass.isNullOrEmpty()) {
                                storeFile = resolvedFile
                                storePassword = ksPass
                                keyAlias = ksAlias
                                keyPassword = keyPass
                                configured = true
                            } else {
                                println("Keystore configuration in local.properties is incomplete or missing file '$ksPath'.")
                            }
                        }
                    }
                } catch (e: Exception) {
                    println("Warning: Failed to read keystore configuration from local.properties: ${e.message}")
                    configured = false
                }
            }

            if (!configured) {
                val isCi = providers.environmentVariable("CI").orNull.equals("true", ignoreCase = true)
                if (!isCi) {
                    val debugConfig = signingConfigs.getByName("debug")
                    storeFile = debugConfig.storeFile
                    storePassword = debugConfig.storePassword
                    keyAlias = debugConfig.keyAlias
                    keyPassword = debugConfig.keyPassword
                    println("Local dev notice: Release keystore not configured; falling back to debug signing config.")
                }
            }
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/androidx/**/LICENSE.txt",
                "/META-INF/*.version",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "google/protobuf/*.proto",
            )
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            it.maxHeapSize = "1024m"
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        checkTestSources = false
        lintConfig = file("lint.xml")
    }
}

val isCiEnv = providers.environmentVariable("CI").map { it.equals("true", ignoreCase = true) }.getOrElse(false)
val hasCiKeystoreEnv = providers.environmentVariable("ANDROID_KEYSTORE_PATH").map { it.isNotBlank() }.getOrElse(false)
if (isCiEnv && !hasCiKeystoreEnv) {
    tasks.matching { it.name.contains("Release", ignoreCase = true) }.configureEach {
        doFirst {
            throw GradleException(
                "CRITICAL: Release signing keystore is not configured in CI! Refusing to sign release build with debug keystore."
            )
        }
    }
}

dependencies {
    constraints {
        implementation(libs.protobuf.javalite) {
            because("Enforce floor >= 4.28.2 on transitive protobuf from gplayapi to mitigate CVE-2024-7254")
        }
        implementation(libs.protobuf.java) {
            because("Enforce floor >= 4.28.2 if protobuf-java is ever pulled transitively")
        }
    }

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.tink.android)
    implementation(libs.aurora.gplayapi)
    implementation(libs.gson)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.retrofit)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.android.apksig)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(composeBom)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4.accessibility)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.ext.junit)

    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

abstract class GenerateOpenSourceLicensesTask : DefaultTask() {
    @get:Input
    abstract val componentMetadataLines: ListProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val projectLicenseFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputAssetsDir: DirectoryProperty

    @get:OutputFile
    abstract val markdownReportFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val outDir = outputAssetsDir.get().asFile.resolve("licenses")
        outDir.mkdirs()

        val gplText = projectLicenseFile.get().asFile.readText(Charsets.UTF_8)
        outDir.resolve("gpl-3.0.txt").writeText(gplText, Charsets.UTF_8)

        val entries = componentMetadataLines.get()
            .mapNotNull { line ->
                val parts = line.split("\t")
                if (parts.size < 7) return@mapNotNull null
                val artifactPath = parts[6]
                val noticeText = if (artifactPath.isNotBlank() && File(artifactPath).isFile) {
                    extractNoticeFromArchive(File(artifactPath))
                } else ""
                mapOf(
                    "coordinate" to parts[0],
                    "name" to parts[1],
                    "version" to parts[2],
                    "licenseName" to parts[3],
                    "licenseUrl" to parts[4],
                    "projectUrl" to parts[5],
                    "notice" to noticeText
                )
            }
            .sortedWith(compareBy<Map<String, String>> { it["name"]?.lowercase().orEmpty() }.thenBy { it["coordinate"].orEmpty() })

        val json = JsonOutput.prettyPrint(JsonOutput.toJson(entries))
        outDir.resolve("third_party_notices.json").writeText(json, Charsets.UTF_8)

        val md = buildString {
            appendLine("# Third-Party Software Notices")
            appendLine()
            appendLine("Generated automatically from ApkUp's resolved `releaseRuntimeClasspath` dependencies (${entries.size} libraries, including transitive dependencies).")
            appendLine()
            appendLine("ApkUp itself is licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)** — see [`LICENSE`](LICENSE) and the [Licensing & Third-Party Notices guide](website/src/data/wiki/Licensing-and-Third-Party-Notices.md).")
            appendLine()
            appendLine("| Library | Coordinate | Version | License |")
            appendLine("|---|---|---|---|")
            entries.forEach { e ->
                val name = e["name"].orEmpty().replace("|", "\\|")
                val coord = e["coordinate"].orEmpty()
                val ver = e["version"].orEmpty()
                val lic = e["licenseName"].orEmpty().ifBlank { "See upstream project" }.replace("|", "\\|")
                val url = e["projectUrl"].orEmpty()
                val linkedName = if (url.startsWith("http")) "[$name]($url)" else name
                appendLine("| $linkedName | `$coord` | `$ver` | $lic |")
            }
        }
        markdownReportFile.get().asFile.writeText(md, Charsets.UTF_8)
    }

    private fun extractNoticeFromArchive(file: File): String {
        return runCatching {
            ZipFile(file).use { zip ->
                val noticeEntries = zip.entries().asSequence()
                    .filter { !it.isDirectory }
                    .filter { entry ->
                        val lower = entry.name.lowercase()
                        lower.contains("notice") || lower.endsWith("license.txt") || lower.endsWith("license")
                    }
                    .take(2)
                    .toList()
                noticeEntries.joinToString("\n\n---\n\n") { entry ->
                    zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { reader ->
                        val text = reader.readText().trim()
                        if (text.length > 4000) text.take(4000) + "\n…" else text
                    }
                }
            }
        }.getOrDefault("")
    }
}

val generateOpenSourceLicenses = tasks.register<GenerateOpenSourceLicensesTask>("generateOpenSourceLicenses") {
    projectLicenseFile.set(rootProject.layout.projectDirectory.file("LICENSE"))
    outputAssetsDir.set(layout.buildDirectory.dir("generated/assets/openSourceLicenses"))
    markdownReportFile.set(rootProject.layout.projectDirectory.file("THIRD_PARTY_NOTICES.md"))

    val releaseCp = configurations.named("releaseRuntimeClasspath")
    componentMetadataLines.set(
        releaseCp.map { cfg ->
            val resolvedArtifacts = cfg.incoming.artifactView { }.artifacts.artifacts
                .mapNotNull { art ->
                    val id = art.id.componentIdentifier
                    if (id is org.gradle.api.artifacts.component.ModuleComponentIdentifier) {
                        "${id.group}:${id.module}" to Triple(id, art.file.absolutePath, id.version)
                    } else null
                }
                .toMap()

            val moduleIds = resolvedArtifacts.values.map { it.first }
            val pomQuery = dependencies.createArtifactResolutionQuery()
                .forComponents(moduleIds)
                .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
                .execute()

            val pomByCoord = mutableMapOf<String, File>()
            pomQuery.resolvedComponents.forEach { comp ->
                val id = comp.id
                if (id is org.gradle.api.artifacts.component.ModuleComponentIdentifier) {
                    val pomArt = comp.getArtifacts(MavenPomArtifact::class.java)
                        .filterIsInstance<ResolvedArtifactResult>()
                        .firstOrNull()
                    if (pomArt != null) {
                        pomByCoord["${id.group}:${id.module}"] = pomArt.file
                    }
                }
            }

            val dbf = DocumentBuilderFactory.newInstance().apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }

            resolvedArtifacts.entries.map { (coord, info) ->
                val (_, artifactPath, version) = info
                val pomFile = pomByCoord[coord]
                var displayName = coord.substringAfter(":")
                var licenseName = ""
                var licenseUrl = ""
                var projectUrl = ""
                if (pomFile != null && pomFile.isFile) {
                    runCatching {
                        val doc = dbf.newDocumentBuilder().parse(pomFile)
                        doc.documentElement.normalize()
                        fun firstTagText(tag: String): String =
                            doc.getElementsByTagName(tag).let { nodes ->
                                (0 until nodes.length)
                                    .map { nodes.item(it) }
                                    .firstOrNull { it.parentNode?.nodeName == "project" }
                                    ?.textContent?.trim().orEmpty()
                            }
                        firstTagText("name").takeIf { it.isNotBlank() }?.let { displayName = it }
                        projectUrl = firstTagText("url")
                        val licNodes = doc.getElementsByTagName("license")
                        if (licNodes.length > 0) {
                            val children = licNodes.item(0).childNodes
                            for (i in 0 until children.length) {
                                val c = children.item(i)
                                when (c.nodeName) {
                                    "name" -> if (licenseName.isBlank()) licenseName = c.textContent?.trim().orEmpty()
                                    "url" -> if (licenseUrl.isBlank()) licenseUrl = c.textContent?.trim().orEmpty()
                                }
                            }
                        }
                    }
                }
                if (licenseName.isBlank() && coord.startsWith("androidx.")) {
                    licenseName = "The Apache Software License, Version 2.0"
                    licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                } else if (licenseName.isBlank() && coord.startsWith("org.jetbrains.kotlin")) {
                    licenseName = "The Apache Software License, Version 2.0"
                    licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                }
                listOf(coord, displayName, version, licenseName, licenseUrl, projectUrl, artifactPath)
                    .joinToString("\t") { it.replace("\t", " ").replace("\n", " ").replace("\r", "") }
            }
        }
    )
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            generateOpenSourceLicenses,
            GenerateOpenSourceLicensesTask::outputAssetsDir
        )
    }
}
