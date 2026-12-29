// StreamHub for Windows: a separate build (plain JVM, Compose for Desktop) that compiles the TV
// app's own source files (../app/src/main/java) together with desktop stand-ins for Android's APIs.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}
rootProject.name = "streamhub-desktop"
