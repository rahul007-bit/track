package app.track.app.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppMessageDuration(val millis: Long) {
    SHORT(2_500L),
    LONG(4_500L),
}

data class AppMessage(val id: Long, val text: String, val duration: AppMessageDuration)

/** Newest message replaces the visible one; a stale dismiss call does nothing. */
internal class AppMessageQueue {
    private val _current = MutableStateFlow<AppMessage?>(null)
    val current: StateFlow<AppMessage?> = _current.asStateFlow()
    private var nextId = 0L

    @Synchronized
    fun show(text: String, duration: AppMessageDuration): AppMessage {
        val message = AppMessage(id = ++nextId, text = text, duration = duration)
        _current.value = message
        return message
    }

    @Synchronized
    fun dismiss(id: Long): Boolean {
        if (_current.value?.id != id) return false
        _current.value = null
        return true
    }
}

/** App-wide transient messages, shown by the single host at the activity root. */
object AppMessages {
    private val queue = AppMessageQueue()
    val current: StateFlow<AppMessage?> get() = queue.current

    fun show(text: String, duration: AppMessageDuration = AppMessageDuration.SHORT) {
        queue.show(text, duration)
    }

    fun dismiss(id: Long) {
        queue.dismiss(id)
    }
}
