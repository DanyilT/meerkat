package com.danyt.meerkat.feature.terminal

import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StoppableTest {
    /** Holds a thread, as a socket does that waits for an answer. */
    private val answer = CountDownLatch(1)
    private val waiting = CompletableDeferred<Unit>()

    private fun hold() {
        waiting.complete(Unit)
        answer.await()
    }

    @After
    fun letGo() = answer.countDown()

    @Test
    fun `stopping does not wait for what cannot be stopped`() = runBlocking {
        val one = launch(Dispatchers.IO) { stoppable { hold() } }
        withTimeout(5_000) { waiting.await() }
        withTimeout(5_000) { one.cancelAndJoin() }
    }

    @Test
    fun `nor does the end of a scan, which keeps what it has found`() = runBlocking {
        val found = mutableListOf<Int>()
        val scan: Flow<Int> = flow {
            emit(1)
            emit(2)
            hold()
        }
        val job = launch(Dispatchers.IO) { scan.stoppable().collect(found::add) }
        withTimeout(5_000) { waiting.await() }
        withTimeout(5_000) { while (found.size < 2) delay(5) }
        withTimeout(5_000) { job.cancelAndJoin() }
        assertEquals(listOf(1, 2), found)
    }

    @Test
    fun `results and errors come through as they are`() {
        assertEquals(5, runBlocking { stoppable { 5 } })
        assertEquals((1..200).toList(), runBlocking { flow { repeat(200) { emit(it + 1) } }.stoppable().toList() })
        assertThrows(IOException::class.java) { runBlocking { stoppable { throw IOException("gone") } } }
        assertThrows(IOException::class.java) {
            runBlocking { flow<Int> { throw IOException("gone") }.stoppable().toList() }
        }
    }
}
