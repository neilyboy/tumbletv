package tv.vanilla.live

import kotlinx.coroutines.*

/** Main-thread owner of a single pending game action, never of the stream already playing. */
internal class GameSelection(private val changed: (String?) -> Unit) {
    private var current: Job? = null
    fun cancel(): Boolean {
        val old = current ?: return false
        current = null
        changed(null)
        old.cancel()
        return true
    }

    fun <T> start(scope: CoroutineScope, label: String, lookup: suspend () -> T, use: (T) -> Unit) {
        cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = lookup()
            if (current === coroutineContext[Job] && isActive) {
                current = null
                changed(null)
                use(result)
            }
        }
        current = job
        changed(label)
        job.invokeOnCompletion {
            if (current === job) {
                current = null
                changed(null)
            }
        }
        job.start()
    }
}
