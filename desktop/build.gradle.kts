import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
    kotlin("plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
    application
}

group = "io.github.sreepv43"
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
version = "1.0.$buildNumber"

repositories {
    // Google's mirror of Maven Central first: Central itself often refuses CI ("429 Too Many Requests").
    maven("https://maven-central.storage-download.googleapis.com/maven2/")
    mavenCentral()
    google()
}

val onWindows = System.getProperty("os.name").startsWith("Windows")
val libtorrent = "2.1.0-39"
val torrentNative: Configuration by configurations.creating { isTransitive = false }

dependencies {
    implementation(if (onWindows) compose.desktop.windows_x64 else compose.desktop.linux_x64)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.androidx.navigation:navigation-compose:2.8.0-alpha11")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    implementation("org.libtorrent4j:libtorrent4j:$libtorrent")
    // libmpv, the player (called through its C API).
    implementation("net.java.dev.jna:jna:5.15.0")
    torrentNative("org.libtorrent4j:libtorrent4j-${if (onWindows) "windows" else "linux"}:$libtorrent")
    testImplementation("junit:junit:4.13.2")
    testImplementation(compose.desktop.uiTestJUnit4)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The app's sources, minus the files that only make sense on Android; each has a desktop
// counterpart in this project (same package and names).
val androidOnly = listOf(
    "MainActivity.kt", "StreamHubApp.kt", "data/WatchNext.kt", "download/DownloadService.kt", "download/DownloadStorage.kt",
    "player/AudioOutput.kt", "player/PlayerActivity.kt", "ui/ViewModels.kt", "ui/components/StorageChooser.kt", "update/Updater.kt",
)

val buildConfig by tasks.registering {
    val out = layout.buildDirectory.dir("generated/buildconfig")
    val values = mapOf(
        "VERSION_NAME" to "0.2.$buildNumber",
        "UPDATE_REPO" to "sreepv43-lab/Test",
        "TRAKT_CLIENT_ID" to System.getenv("TRAKT_CLIENT_ID").orEmpty(),
        "TRAKT_CLIENT_SECRET" to System.getenv("TRAKT_CLIENT_SECRET").orEmpty(),
    )
    val number = buildNumber
    inputs.property("values", values)
    inputs.property("number", number)
    outputs.dir(out)
    doLast {
        val file = out.get().file("io/github/sreepv43/streamhub/BuildConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "package io.github.sreepv43.streamhub\n\nobject BuildConfig {\n    const val BUILD_NUMBER = $number\n" +
                values.entries.joinToString("") { (k, v) -> "    const val $k = \"$v\"\n" } + "}\n",
        )
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    sourceSets.main {
        kotlin.srcDir("../app/src/main/java")
        kotlin.srcDir(buildConfig)
        // Paths inside ../app; the counterparts here live in src/main/kotlin/streamhub.
        kotlin.exclude(androidOnly.map { "io/github/sreepv43/streamhub/$it" })
    }
    // The app's tests of files and folders also run here (on Windows, too).
    sourceSets.test { kotlin.srcDir("../app/src/test/java/io/github/sreepv43/streamhub/media") }
}

application {
    mainClass.set("io.github.sreepv43.streamhub.desktop.MainKt")
}

/** The native libraries (torrent engine, and on Windows the player) next to each other in one folder. */
val nativeLibraries by tasks.registering(Sync::class) {
    from({ torrentNative.map { zipTree(it) } }) {
        include("**/x86_64/*.dll", "**/x86_64/*.so")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    // CI puts libmpv-2.dll here (see the workflow); on Linux the system's libmpv is used.
    from("native")
    into(layout.buildDirectory.dir("native"))
}

tasks.named<JavaExec>("run") {
    dependsOn(nativeLibraries)
    systemProperty("streamhub.native", layout.buildDirectory.dir("native").get().asFile.path)
}

tasks.test {
    dependsOn(nativeLibraries)
    systemProperty("streamhub.native", layout.buildDirectory.dir("native").get().asFile.path)
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// ---- Installer (built on Windows with the JDK's jpackage + WiX 3): its own Java and player inside ----

val installerInput by tasks.registering(Sync::class) {
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    from(nativeLibraries) { into("native") }
    from("packaging/THIRD-PARTY.txt")
    into(layout.buildDirectory.dir("installer/input"))
}

val jpackage = File(System.getProperty("java.home"), "bin/jpackage" + if (onWindows) ".exe" else "").path
val appModules = listOf(
    "java.base", "java.desktop", "java.instrument", "java.logging", "java.management", "java.naming", "java.net.http", "java.prefs",
    "java.sql", "java.xml", "jdk.unsupported", "jdk.crypto.ec", "jdk.charsets", "jdk.zipfs",
) + if (onWindows) listOf("jdk.crypto.mscapi") else emptyList()

/** The program with its Java, not packed yet (CI starts it as a check). */
val appImage by tasks.registering(Exec::class) {
    dependsOn(installerInput)
    val out = layout.buildDirectory.dir("installer/image").get().asFile
    doFirst { out.deleteRecursively() }
    commandLine(
        jpackage, "--type", "app-image",
        "--name", "StreamHub",
        "--app-version", project.version.toString(),
        "--description", "StreamHub",
        "--vendor", "StreamHub",
        "--input", layout.buildDirectory.dir("installer/input").get().asFile.path,
        "--main-jar", tasks.jar.get().archiveFileName.get(),
        "--main-class", application.mainClass.get(),
        "--java-options", "-Xmx1500m",
        "--java-options", "-Dstreamhub.native=\$APPDIR/native",
        "--add-modules", appModules.joinToString(","),
        "--icon", file(if (onWindows) "packaging/streamhub.ico" else "src/main/resources/icon.png").path,
        "--dest", out.path,
    )
}

val windowsInstaller by tasks.registering(Exec::class) {
    dependsOn(appImage)
    val out = layout.buildDirectory.dir("installer/out").get().asFile
    doFirst { out.deleteRecursively() }
    commandLine(
        jpackage, "--type", "exe",
        "--app-image", layout.buildDirectory.dir("installer/image/StreamHub").get().asFile.path,
        "--name", "StreamHub",
        "--app-version", project.version.toString(),
        "--description", "StreamHub",
        "--vendor", "StreamHub",
        // For the current user (no administrator needed); a newer installer replaces the old version.
        "--win-per-user-install",
        "--win-upgrade-uuid", "2c0b8a54-6a0e-4f0e-9a55-1f7c5d2b7e31",
        "--win-menu", "--win-menu-group", "StreamHub",
        "--win-shortcut",
        "--dest", out.path,
    )
}
