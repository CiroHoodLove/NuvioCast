package com.nuvio.tv.refresh

import android.os.Looper
import android.os.Process
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * G3: dedicated background-priority dispatcher for all refresh & WorkManager work.
 */
object RefreshDispatcher {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(
            {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                runnable.run()
            },
            "nv-refresh",
        ).apply { isDaemon = true }
    }

    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    fun requireNotMainThread() {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "NvRefresh: refresh work must never run on the main thread"
        }
    }
}