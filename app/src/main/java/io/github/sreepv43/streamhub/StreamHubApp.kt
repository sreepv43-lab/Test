package io.github.sreepv43.streamhub

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import io.github.sreepv43.streamhub.data.CrashReports

class StreamHubApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashReports.install(this)
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(BackgroundWatcher())
    }

    /** Lets the torrent engine rest once no StreamHub screen has been visible for a while. */
    private inner class BackgroundWatcher : ActivityLifecycleCallbacks {
        private var started = 0
        private val handler = Handler(Looper.getMainLooper())
        private val release = Runnable { if (started == 0) container.torrents.releaseIdle() }

        override fun onActivityStarted(activity: Activity) {
            started++
            handler.removeCallbacks(release)
        }

        override fun onActivityStopped(activity: Activity) {
            started = (started - 1).coerceAtLeast(0)
            if (started == 0) handler.postDelayed(release, BACKGROUND_RELEASE_MS)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    private companion object {
        const val BACKGROUND_RELEASE_MS = 30_000L
    }

    /** Poster/backdrop loading tuned for TV boxes with little RAM and slow storage. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { container.mediaHttp }
        .allowRgb565(true)
        .crossfade(false)
        .respectCacheHeaders(false)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.2).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("images"))
                .maxSizeBytes(150L * 1024 * 1024)
                .build()
        }
        .build()
}
