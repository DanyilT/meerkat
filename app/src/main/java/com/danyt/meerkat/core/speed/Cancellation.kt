package com.danyt.meerkat.core.speed

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Runs [block], and if the calling coroutine is cancelled meanwhile, calls [onCancel] at once from another
 * thread.
 *
 * Blocking socket calls do not notice coroutine cancellation: a read or write can wait for many minutes when the
 * other side goes quiet. Closing their socket in [onCancel] makes them fail straight away, so Stop really stops
 * and the connection (or a listening port) is let go.
 */
internal suspend fun <T> closingOnCancel(onCancel: () -> Unit, block: suspend CoroutineScope.() -> T): T =
    coroutineScope {
        val finished = AtomicBoolean(false)
        val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } catch (cancelled: CancellationException) {
                if (!finished.get()) onCancel()
                throw cancelled
            }
        }
        try {
            block()
        } catch (error: IOException) {
            // A socket closed by onCancel fails its call; that is the cancellation, not an error of its own.
            ensureActive()
            throw error
        } finally {
            finished.set(true)
            watcher.cancel()
        }
    }
