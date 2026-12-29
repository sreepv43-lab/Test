package android.os

object Build {
    val MODEL: String = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull() ?: "computer"
    val MANUFACTURER: String = System.getProperty("os.name")
    val SUPPORTED_ABIS: Array<String> = arrayOf(System.getProperty("os.arch"))

    object VERSION {
        val RELEASE: String = System.getProperty("os.version")
        const val SDK_INT = 0
    }
}

object SystemClock {
    fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000
}
