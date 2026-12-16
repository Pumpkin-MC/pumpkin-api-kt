package org.pumpkinmc.plugin

import kotlin.test.*

class PluginCleanupTest {
    @Test fun closesInReverseOrderAndOnlyOnce() {
        val cleanup = PluginCleanup()
        val calls = mutableListOf<Int>()
        cleanup.onCleanup { calls.add(1) }
        val early = cleanup.onCleanup { calls.add(2) }
        cleanup.onCleanup { calls.add(3) }
        early.close()
        early.close()
        cleanup.close().getOrThrow()
        cleanup.close().getOrThrow()
        assertEquals(listOf(2, 3, 1), calls)
        assertFailsWith<IllegalStateException> { cleanup.onCleanup {} }
    }

    @Test fun continuesAfterFailureAndPreservesAllErrors() {
        val cleanup = PluginCleanup()
        val first = IllegalStateException("first")
        val second = IllegalArgumentException("second")
        var lastRan = false
        cleanup.onCleanup { lastRan = true }
        cleanup.onCleanup { throw second }
        cleanup.onCleanup { throw first }
        assertSame(first, cleanup.close().exceptionOrNull())
        assertTrue(lastRan)
        assertEquals(listOf(second), first.suppressedExceptions)
        assertTrue(cleanup.close().isSuccess)
    }

    @Test fun reentrantCloseDoesNotRepeatActions() {
        val cleanup = PluginCleanup()
        var calls = 0
        lateinit var handle: CleanupHandle
        handle = cleanup.onCleanup {
            calls++
            handle.close()
            cleanup.close().getOrThrow()
        }
        cleanup.close().getOrThrow()
        assertEquals(1, calls)
    }

    @Test fun callbackFailureRemainsPrimary() {
        val callback = IllegalStateException("callback")
        val teardown = IllegalArgumentException("teardown")
        assertSame(callback, finishWithCleanup(Result.failure(callback), Result.failure(teardown)).exceptionOrNull())
        assertEquals(listOf(teardown), callback.suppressedExceptions)
        assertSame(teardown, finishWithCleanup(Result.success(Unit), Result.failure(teardown)).exceptionOrNull())
        assertTrue(finishWithCleanup(Result.success(Unit), Result.success(Unit)).isSuccess)
    }

    @Test fun sameFailureIsNotSuppressedOntoItself() {
        val error = IllegalStateException()
        assertSame(error, finishWithCleanup(Result.failure(error), Result.failure(error)).exceptionOrNull())
        assertTrue(error.suppressedExceptions.isEmpty())
    }
}
