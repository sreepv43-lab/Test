package io.github.sreepv43.streamhub

import android.content.Context
import java.io.File

/** The Windows counterpart of the Android application object: the data folder and the shared [AppContainer]. */
class StreamHubApp(dataDir: File) : Context(dataDir) {
    val container = AppContainer(this)
}
