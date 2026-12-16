package org.pumpkinmc.plugin

import kotlin.test.*
import org.junit.jupiter.api.BeforeEach
import org.pumpkinmc.api.Logging
import org.pumpkinmc.api.Server

class SynchronousCallbackTest {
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

    @Test fun managedTaskFinishesBeforeTheExportReturns() {
        var ran = 0
        plugin.tasks.afterTicks(1uL) { ran++ }
        val server = Server.Server()
        PluginRootFunctionsExportsImpl.handleTask(0x8000_0000u, server)
        assertEquals(1, ran)
        assertEquals(1, server.closes)
        assertTrue(Logging.messages.isEmpty())
    }

    @Test fun managedTaskFailureIsLoggedAndContained() {
        plugin.tasks.afterTicks(1uL) { error("Task failed") }
        val server = Server.Server()
        PluginRootFunctionsExportsImpl.handleTask(0x8000_0000u, server)
        // The real handle ignores repeated closes. This test binding counts both close attempts.
        assertTrue(server.closes >= 1)
        assertEquals(1, Logging.messages.count { "handleTask" in it && "Task failed" in it })
    }
}
