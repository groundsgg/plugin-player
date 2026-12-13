package gg.grounds.player.settings

/** Virtual clock shared by existing flows; only expiry tests explicitly advance it. */
internal open class ControlledFeedbackScheduler : SettingsFeedbackScheduler {
    private data class Task(val at: Long, val run: () -> Unit, var cancelled: Boolean = false)

    private val tasks = mutableListOf<Task>()
    private var now = 0L
    var closed = false

    override fun schedule(delayMillis: Long, action: () -> Unit): AutoCloseable {
        check(!closed)
        val task = Task(now + delayMillis, action)
        tasks += task
        return AutoCloseable { task.cancelled = true }
    }

    fun advance(millis: Long) {
        now += millis
        val due = tasks.filter { it.at <= now }
        tasks.removeAll(due.toSet())
        due.filterNot { it.cancelled }.forEach { it.run() }
    }

    fun latestAction(): () -> Unit = tasks.last().run

    override fun close() {
        closed = true
        tasks.forEach { it.cancelled = true }
        tasks.clear()
    }
}
