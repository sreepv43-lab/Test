// StreamHub Server: a separate build (plain JVM, no Android), run on a home computer or NAS.
pluginManagement {
    repositories {
        // Google's mirror of Maven Central first: Central itself often refuses CI ("429 Too Many Requests").
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
rootProject.name = "streamhub-server"
