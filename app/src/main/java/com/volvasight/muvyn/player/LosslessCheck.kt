package com.volvasight.muvyn.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Hands the lossless server's check page token to [com.volvasight.muvyn.data.source.PlaybackSession]; the page itself runs in LosslessCheckHost. */
class LosslessCheck {
    enum class State { Idle, Running, Interactive, Failed }

    private val _state = MutableStateFlow(State.Idle)
    val state: StateFlow<State> = _state
    private var hosts = 0
    private var pending: CompletableDeferred<String?>? = null

    /** For PlaybackSession.token: null at once when no host is on screen; else Running until onToken/onError/90 s. */
    suspend fun token(): String? {
        val d = synchronized(this) {
            if (hosts == 0) return null
            pending?.takeIf { it.isActive } ?: CompletableDeferred<String?>().also { pending = it; _state.value = State.Running }
        }
        try {
            return withTimeoutOrNull(WAIT_MS) { d.await() }
        } finally {
            // gave up waiting: the page must not keep running unseen
            synchronized(this) { if (pending === d && d.isActive) { d.cancel(); pending = null; _state.value = State.Failed } }
        }
    }

    @Synchronized fun attach() { hosts++ }
    @Synchronized fun detach() { hosts = maxOf(0, hosts - 1) }

    fun onToken(t: String) = finish(t, State.Idle)
    fun onError() = finish(null, State.Failed)

    @Synchronized fun onInteractive(on: Boolean) {
        if (pending?.isActive == true) _state.value = if (on) State.Interactive else State.Running
    }

    /** Failed -> Idle. */
    fun dismiss() { _state.compareAndSet(State.Failed, State.Idle) }

    @Synchronized private fun finish(t: String?, next: State) {
        val d = pending?.takeIf { it.isActive } ?: return
        pending = null
        _state.value = next
        d.complete(t)
    }

    private companion object { const val WAIT_MS = 90_000L }
}
