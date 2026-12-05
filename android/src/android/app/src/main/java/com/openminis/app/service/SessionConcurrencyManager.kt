package com.openminis.app.service

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.LinkedList
import kotlin.coroutines.resume

/**
 * Limits concurrent agent loop sessions to [maxConcurrent].
 * Excess sessions are suspended in a FIFO queue until a slot frees up.
 */
object SessionConcurrencyManager {
    // nanoMuse: the agent can now spawn subagents, so up to 20 agent loops
    // may run at once (the calling turn plus 19 subagents). Each loop is a
    // full model call, so the cap stays a real number: a phone cannot run an
    // unbounded number of them.
    const val MAX_CONCURRENT = 20

    /** [T-STALL-DIAG] Heartbeat cadence while a turn is blocked on a slot. */
    private const val SLOT_WAIT_WARN_MS = 10_000L

    private val _runningSessions = MutableStateFlow<Set<String>>(emptySet())
    val runningSessions: StateFlow<Set<String>> = _runningSessions.asStateFlow()

    private val _suspendedSessions = MutableStateFlow<List<String>>(emptyList())
    val suspendedSessions: StateFlow<List<String>> = _suspendedSessions.asStateFlow()

    private data class Waiter(val sessionId: String, val continuation: CancellableContinuation<Unit>)
    private val waitQueue = LinkedList<Waiter>()

    suspend fun acquireSlot(sessionId: String) {
        // nanoMuse: the free-slot check and the take are one atomic step.
        // Before this, two turns could both see a free slot and both take
        // it, running more loops than the cap allows.
        val admitted = synchronized(this@SessionConcurrencyManager) {
            if (_runningSessions.value.size < MAX_CONCURRENT) {
                _runningSessions.value = _runningSessions.value + sessionId
                true
            } else {
                false
            }
        }
        if (admitted) {
            // [T-STALL-DIAG] Fast path taken — record who now holds slots so a
            // later leak can be traced back to the turn that opened it.
            println(
                "[T-STALL-DIAG] slot ACQUIRED-fast sid=$sessionId " +
                    "running=${_runningSessions.value.size}/$MAX_CONCURRENT " +
                    "holders=${_runningSessions.value.joinToString(",")}",
            )
            return
        }

        // [T-STALL-DIAG] SLOW PATH — every slot is taken, so this turn is about
        // to suspend with NO timeout. This is the prime suspect for the reported
        // "new session sits on thinking… forever, nothing in the UI, stop button
        // still armed": if a streamJob is killed before its `finally`
        // (process death, cancellation gap), its id is never removed from
        // _runningSessions, and after MAX_CONCURRENT such leaks EVERY new turn
        // blocks here silently and indefinitely.
        //
        // Log WHO holds the slots at the moment we start waiting, then emit a
        // heartbeat while still blocked, so the log distinguishes:
        //   - "waiting, holders are real live sessions"  → legitimate queueing
        //   - "waiting, holders are stale/unknown ids"   → leaked slots (bug)
        val holdersAtWait = _runningSessions.value.toList()
        val waitStartMs = android.os.SystemClock.elapsedRealtime()
        println(
            "[T-STALL-DIAG] slot WAIT-BEGIN sid=$sessionId " +
                "running=${holdersAtWait.size}/$MAX_CONCURRENT " +
                "holders=${holdersAtWait.joinToString(",")} " +
                "queueDepth=${_suspendedSessions.value.size}",
        )
        val watchdog = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            var waited = 0L
            while (true) {
                kotlinx.coroutines.delay(SLOT_WAIT_WARN_MS)
                waited += SLOT_WAIT_WARN_MS
                println(
                    "[T-STALL-DIAG] slot STILL-WAITING sid=$sessionId waitedMs=$waited " +
                        "holders=${_runningSessions.value.joinToString(",")} " +
                        "queueDepth=${_suspendedSessions.value.size} " +
                        "— if these holders are not live turns, slots have LEAKED",
                )
            }
        }

        // Queue and suspend
        _suspendedSessions.value = _suspendedSessions.value + sessionId
        try {
            // nanoMuse: pin the type to Unit. Without it the compiler infers
            // CancellableContinuation<Nothing>, which does not match Waiter.
            suspendCancellableCoroutine<Unit> { cont ->
                synchronized(this@SessionConcurrencyManager) {
                    waitQueue.add(Waiter(sessionId, cont))
                }
                cont.invokeOnCancellation {
                    synchronized(this@SessionConcurrencyManager) {
                        waitQueue.removeAll { it.sessionId == sessionId }
                        _suspendedSessions.value = _suspendedSessions.value - sessionId
                    }
                }
            }
        } catch (e: CancellationException) {
            // nanoMuse: the slot may already have been granted to this turn
            // (releaseSlot adds the waiter to _runningSessions and then
            // resumes it) before the cancellation landed at the suspension
            // point. Without this the granted slot is never released and,
            // after enough such leaks, every new turn waits forever. A
            // waiter still queued holds no slot, so the release is a no-op
            // for it.
            if (sessionId in _runningSessions.value) {
                releaseSlot(sessionId)
            }
            throw e
        } finally {
            watchdog.cancel()
            println(
                "[T-STALL-DIAG] slot WAIT-END sid=$sessionId " +
                    "waitedMs=${android.os.SystemClock.elapsedRealtime() - waitStartMs}",
            )
        }
    }

    /**
     * [T-STALL-DIAG] Snapshot for the send path to log BEFORE it tries to
     * acquire — so a turn that never reaches "slot acquired" still leaves a
     * record of what the manager looked like at that moment.
     */
    fun diagSnapshot(): String =
        "running=${_runningSessions.value.size}/$MAX_CONCURRENT " +
            "holders=${_runningSessions.value.joinToString(",")} " +
            "suspended=${_suspendedSessions.value.joinToString(",")}"

    @Synchronized
    fun releaseSlot(sessionId: String) {
        val had = sessionId in _runningSessions.value
        _runningSessions.value = _runningSessions.value - sessionId
        println(
            "[T-STALL-DIAG] slot RELEASED sid=$sessionId wasHeld=$had " +
                "running=${_runningSessions.value.size}/$MAX_CONCURRENT " +
                "holders=${_runningSessions.value.joinToString(",")}",
        )

        // Resume the next waiter that is still alive. A waiter cancelled
        // while queued must not be granted a slot it can never use.
        // nanoMuse: grant-then-cancel no longer strands a slot.
        while (true) {
            val next = synchronized(this) { waitQueue.pollFirst() } ?: break
            if (next.continuation.isCancelled) {
                _suspendedSessions.value = _suspendedSessions.value - next.sessionId
                continue
            }
            _suspendedSessions.value = _suspendedSessions.value - next.sessionId
            _runningSessions.value = _runningSessions.value + next.sessionId
            next.continuation.resume(Unit)
            break
        }
    }

    fun isSuspended(sessionId: String): Boolean = sessionId in _suspendedSessions.value
}
