package org.pumpkinmc.plugin

import kotlin.coroutines.suspendCoroutine
import kotlin.test.*
import org.junit.jupiter.api.BeforeEach
import org.pumpkinmc.api.Logging
import org.pumpkinmc.api.Server

class SuspendDriverTest {
    private class TestPlugin : PumpkinPlugin() {
        override fun metadata() = PluginMetadata()
    }

    private lateinit var plugin: TestPlugin

    @BeforeEach fun reset() {
        Class.forName("org.pumpkinmc.plugin.PumpkinPluginKt").getDeclaredField("pluginInstance").apply {
            isAccessible = true
            set(null, null)
        }
        plugin = TestPlugin()
        factoryPlugin = plugin
        factoryFailure = null
        Logging.messages.clear()
        Logging.failure = null
    }

    @Test fun returnsTheValueOfACallbackThatNeverSuspends() {
        assertEquals(42, runCallback { 42 })
    }

    @Test fun propagatesAnExceptionFromTheCallback() {
        val failure = IllegalStateException("callback")
        assertSame(failure, assertFailsWith<IllegalStateException> { runCallback<Unit> { throw failure } })
    }

    @Test fun rejectsACallbackThatSuspends() {
        val failure = assertFailsWith<IllegalStateException> {
            runCallback { suspendCoroutine<Unit> { } }
        }
        assertTrue("suspended" in failure.message.orEmpty())
    }

    @Test fun managedTaskThatRunsSuspendingCodeIsAcceptedWhenItDoesNotSuspend() {
        var ran = 0
        plugin.tasks.afterTicks(1uL) { ran++ }
        val server = Server.Server()
        PluginRootFunctionsExportsImpl.handleTask(0x8000_0000u, server)
        assertEquals(1, ran)
        assertEquals(1, server.closes)
        assertTrue(Logging.messages.isEmpty())
    }

    @Test fun managedTaskThatSuspendsIsLoggedAndContained() {
        plugin.tasks.afterTicks(1uL) { suspendCoroutine<Unit> { } }
        val server = Server.Server()
        PluginRootFunctionsExportsImpl.handleTask(0x8000_0000u, server)
        // The real handle's close() is idempotent. The double counts the managed and recovery closes.
        assertTrue(server.closes >= 1)
        assertEquals(1, Logging.messages.count { "handleTask" in it && "suspended" in it })
    }
}
