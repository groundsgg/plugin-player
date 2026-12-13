package gg.grounds.player.settings

import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Owned by one menu; a virtual implementation lets lifecycle tests advance time deterministically.
 */
internal interface SettingsFeedbackScheduler : AutoCloseable {
    fun schedule(delayMillis: Long, action: () -> Unit): AutoCloseable
}

internal class ExecutorSettingsFeedbackScheduler : SettingsFeedbackScheduler {
    private val executor =
        ScheduledThreadPoolExecutor(1) { action ->
                Thread(action, "settings-feedback").apply { isDaemon = true }
            }
            .apply { removeOnCancelPolicy = true }

    override fun schedule(delayMillis: Long, action: () -> Unit): AutoCloseable =
        synchronized(executor) {
            if (executor.isShutdown) return@synchronized AutoCloseable {}
            val task = executor.schedule(action, delayMillis, TimeUnit.MILLISECONDS)
            AutoCloseable { task.cancel(false) }
        }

    override fun close() {
        synchronized(executor) { executor.shutdownNow() }
    }
}
