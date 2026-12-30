// StreamHub for Windows: a separate build (plain JVM, Compose for Desktop) that compiles the TV
// app's own source files (../app/src/main/java) together with desktop stand-ins for Android's APIs.
pluginManagement {
    repositories {
        // Google's mirror of Maven Central first: Central itself often refuses CI ("429 Too Many Requests").
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}
rootProject.name = "streamhub-desktop"
