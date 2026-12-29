package android.util

object Log {
    fun w(tag: String, message: String, error: Throwable? = null): Int = line("W", tag, message, error)
    fun i(tag: String, message: String): Int = line("I", tag, message, null)
    fun e(tag: String, message: String, error: Throwable? = null): Int = line("E", tag, message, error)

    private fun line(level: String, tag: String, message: String, error: Throwable?): Int {
        System.err.println("$level/$tag: $message" + (error?.let { " ($it)" } ?: ""))
        return 0
    }
}
