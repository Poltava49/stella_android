package com.samantha.assistant

import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** The one existing process-wide queued/running slot, shared by manual and service memory. */
internal object MemoryCommandWorker {
    private val busy = AtomicBoolean()
    private val worker = Executors.newSingleThreadExecutor()
    fun isBusy(): Boolean = busy.get()
    fun enqueueIfIdle(task: Runnable, afterRelease: () -> Unit): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        try {
            worker.execute {
                var primary: Throwable? = null
                try { task.run() } catch (failure: Throwable) { primary = failure }
                finally {
                    busy.set(false)
                    try { afterRelease() } catch (failure: Throwable) {
                        if (primary == null) primary = failure
                        else if (primary !== failure) try { primary!!.addSuppressed(failure) } catch (_: Throwable) { }
                    }
                }
                primary?.let { throw it }
            }
        } catch (_: RejectedExecutionException) { busy.set(false); return false }
        return true
    }
}
