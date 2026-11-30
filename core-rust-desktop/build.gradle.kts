import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val rustProjectDir: File = rootProject.layout.projectDirectory.dir("core-rust/rust").asFile
val generatedUniFfiFileDir: File = layout.buildDirectory.dir("generated/uniffi/kotlin").get().asFile
val generatedNativeResourceDir: File = layout.buildDirectory.dir("generated/uniffi/resources").get().asFile

val buildRustCoreDesktop = tasks.register<Exec>("buildRustCoreDesktop") {
    group = "rust"
    description = "Compiles apkup_rust_core for the host desktop OS and generates UniFFI Kotlin bindings"
    workingDir = rustProjectDir

    inputs.dir(File(rustProjectDir, "src"))
    inputs.file(File(rustProjectDir, "Cargo.toml"))
    outputs.dir(generatedUniFfiFileDir)
    outputs.dir(generatedNativeResourceDir)

    val cargoHomeBin = "D:\\DevCache\\cargo\\bin"
    val currentPath = providers.environmentVariable("PATH").orNull.orEmpty()
    environment("PATH", "$cargoHomeBin${File.pathSeparator}$currentPath")

    val outBindings = generatedUniFfiFileDir.absolutePath
    val targetRoot = providers.environmentVariable("CARGO_TARGET_DIR").orNull?.takeIf { it.isNotBlank() }
        ?: File(rustProjectDir, "target").absolutePath

    val osName = System.getProperty("os.name").lowercase()
    val isWindows = osName.contains("win")
    val isMac = osName.contains("mac")

    val hostLibFile = when {
        isWindows -> File(targetRoot, "release/apkup_rust_core.dll").absolutePath
        isMac -> File(targetRoot, "release/libapkup_rust_core.dylib").absolutePath
        else -> File(targetRoot, "release/libapkup_rust_core.so").absolutePath
    }

    val jnaResourceSubdir = when {
        isWindows -> "win32-x86-64"
        isMac -> "darwin-aarch64"
        else -> "linux-x86-64"
    }
    val jnaLibName = when {
        isWindows -> "apkup_rust_core.dll"
        isMac -> "libapkup_rust_core.dylib"
        else -> "libapkup_rust_core.so"
    }
    val targetResourceDir = File(generatedNativeResourceDir, jnaResourceSubdir)
    val targetResourceFile = File(targetResourceDir, jnaLibName).absolutePath
    generatedUniFfiFileDir.mkdirs()
    targetResourceDir.mkdirs()

    if (isWindows) {
        commandLine(
            "cmd", "/c",
            "cargo build --release --lib && " +
                "copy /Y \"$hostLibFile\" \"$targetResourceFile\" >nul && " +
                "cargo run --bin uniffi-bindgen -- generate --library \"$hostLibFile\" --crate apkup_rust_core --language kotlin --out-dir \"$outBindings\" --no-format"
        )
    } else {
        commandLine(
            "sh", "-c",
            "cargo build --release --lib && " +
                "cp \"$hostLibFile\" \"$targetResourceFile\" && " +
                "cargo run --bin uniffi-bindgen -- generate --library \"$hostLibFile\" --crate apkup_rust_core --language kotlin --out-dir \"$outBindings\" --no-format"
        )
    }
}

sourceSets["main"].kotlin.srcDir(generatedUniFfiFileDir)
sourceSets["main"].resources.srcDir(generatedNativeResourceDir)

tasks.named("compileKotlin") {
    dependsOn(buildRustCoreDesktop)
}

tasks.named("processResources") {
    dependsOn(buildRustCoreDesktop)
}

dependencies {
    api(project(":core-domain"))
    implementation(libs.jna.jvm)
    testImplementation(libs.junit)
}
