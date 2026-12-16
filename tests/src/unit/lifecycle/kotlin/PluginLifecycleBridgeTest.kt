package org.pumpkinmc.plugin

import kotlin.test.*
import org.junit.jupiter.api.BeforeEach
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Scheduler
import org.pumpkinmc.api.runtime.ComponentException

class PluginLifecycleBridgeTest {
    private class TestPlugin : PumpkinPlugin() {
        var initialize: () -> Unit = {}
        var load: (PluginContext) -> Result<Unit> = { Result.success(Unit) }
        var unload: (PluginContext) -> Result<Unit> = { Result.success(Unit) }
        override fun metadata() = PluginMetadata()
        override fun initPlugin() = initialize()
        override fun onLoad(context: PluginContext) = load(context)
        override fun onUnload(context: PluginContext) = unload(context)
    }
    private lateinit var plugin: TestPlugin

    private fun assertLifecycleFailure(original: Throwable, result: Result<Unit>): ComponentException {
        val encoded = assertIs<ComponentException>(result.exceptionOrNull())
        assertIs<String>(encoded.value)
        if (encoded !== original) assertSame(original, encoded.suppressedExceptions.single())
        return encoded
    }

    @BeforeEach fun resetFactory() {
        // Reset the plugin instance between tests. This only changes the JVM test copy.
        Class.forName("org.pumpkinmc.plugin.PumpkinPluginKt").getDeclaredField("pluginInstance").apply {
            isAccessible = true
            set(null, null)
        }
        plugin = TestPlugin()
        factoryPlugin = plugin
        factoryFailure = null
        Scheduler.cancelled.clear()
        Scheduler.nextId = 0u
    }

    @Test fun failedInitRunsCleanupAndPreservesTheOriginalError() {
        val original = IllegalArgumentException("init")
        val cleanupError = IllegalStateException("cleanup")
        var cleaned = 0
        plugin.initialize = {
            plugin.cleanup.onCleanup { cleaned++; throw cleanupError }
            throw original
        }
        assertSame(original, assertFailsWith<IllegalArgumentException> {
            PluginRootFunctionsExportsImpl.initPlugin()
        })
        assertEquals(1, cleaned)
        assertSame(cleanupError, original.suppressedExceptions.single())
        assertFailsWith<IllegalStateException> { plugin.cleanup.onCleanup {} }
    }

    @Test fun returnedLoadFailureCleansResourcesAndClosesContext() {
        val context = Context.Context()
        val original = IllegalArgumentException("load")
        var cleaned = 0
        plugin.load = {
            assertSame(context, it)
            plugin.cleanup.onCleanup { cleaned++ }
            Result.failure(original)
        }
        assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onLoad(context))
        assertEquals(1, cleaned)
        assertEquals(1, context.closes)
    }

    @Test fun thrownLoadFailureAlsoCancelsTasks() {
        val context = Context.Context()
        val original = IllegalStateException("load")
        var cleaned = 0
        plugin.load = {
            plugin.cleanup.onCleanup { cleaned++ }
            plugin.tasks.afterTicks(10uL) {}
            throw original
        }
        assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onLoad(context))
        assertEquals(1, cleaned)
        assertEquals(listOf(0u), Scheduler.cancelled)
        assertEquals(1, context.closes)
        assertFailsWith<IllegalStateException> { plugin.tasks.afterTicks(1uL) {} }
    }

    @Test fun successfulLoadRetainsActionsUntilUnload() {
        val loadContext = Context.Context()
        val unloadContext = Context.Context()
        var cleaned = 0
        plugin.load = {
            plugin.cleanup.onCleanup {
                assertEquals(0, loadContext.closes)
                cleaned++
            }
            Result.success(Unit)
        }
        plugin.unload = { context ->
            plugin.cleanup.onCleanup { assertEquals(0, context.closes) }
            Result.success(Unit)
        }
        assertTrue(PluginRootFunctionsExportsImpl.onLoad(loadContext).isSuccess)
        assertEquals(0, cleaned)
        assertEquals(0, loadContext.closes)
        assertTrue(PluginRootFunctionsExportsImpl.onUnload(unloadContext).isSuccess)
        assertEquals(1, cleaned)
        assertEquals(1, loadContext.closes)
        assertEquals(1, unloadContext.closes)
        plugin.unload = { Result.success(Unit) }
        assertTrue(PluginRootFunctionsExportsImpl.onUnload(Context.Context()).isSuccess)
        assertEquals(1, cleaned)
    }

    @Test fun returnedUnloadFailurePreservesContextAndCleanupErrors() {
        val original = IllegalArgumentException("unload")
        val contextClose = IllegalStateException("context close")
        val cleanupError = IllegalStateException("cleanup")
        val context = Context.Context().also { it.closeFailure = contextClose }
        plugin.cleanup.onCleanup { throw cleanupError }
        plugin.unload = { Result.failure(original) }
        assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onUnload(context))
        assertEquals(listOf<Throwable>(cleanupError, contextClose), original.suppressedExceptions)
        assertEquals(1, context.closes)
    }

    @Test fun thrownUnloadFailureStillRunsCleanup() {
        val original = IllegalStateException("unload")
        var cleaned = 0
        val context = Context.Context()
        plugin.cleanup.onCleanup { cleaned++ }
        plugin.unload = { throw original }
        assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onUnload(context))
        assertEquals(1, cleaned)
        assertEquals(1, context.closes)
    }

    @Test fun retainedLoadContextClosesAfterUserCleanupAndPreservesCloseFailure() {
        val contextClose = IllegalStateException("context close")
        val context = Context.Context().also { it.closeFailure = contextClose }
        var cleaned = 0
        plugin.load = {
            plugin.cleanup.onCleanup { cleaned++ }
            Result.success(Unit)
        }
        assertTrue(PluginRootFunctionsExportsImpl.onLoad(context).isSuccess)
        assertEquals(0, context.closes)
        assertEquals(0, cleaned)
        assertLifecycleFailure(contextClose, PluginRootFunctionsExportsImpl.onUnload(Context.Context()))
        assertEquals(1, cleaned)
    }

    @Test fun rejectedLoadAfterCleanupStillClosesItsContext() {
        plugin.closeManagedResources().getOrThrow()
        val context = Context.Context()
        assertTrue(PluginRootFunctionsExportsImpl.onLoad(context).isFailure)
        assertEquals(1, context.closes)
    }

    @Test fun validWitStringFailurePreservesExistingComponentException() {
        val original = ComponentException("load failed")
        plugin.load = { Result.failure(original) }
        assertSame(original, assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onLoad(Context.Context())))
    }

    @Test fun invalidComponentExceptionPayloadIsConvertedToAString() {
        val original = ComponentException(42)
        plugin.unload = { Result.failure(original) }
        val encoded = assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onUnload(Context.Context()))
        assertEquals("42", encoded.value)
    }

    @Test fun thrownLoadErrorIsEncodedAsWitString() {
        val original = IllegalArgumentException("registration failed")
        plugin.load = { throw original }
        assertEquals("registration failed", assertLifecycleFailure(original,
            PluginRootFunctionsExportsImpl.onLoad(Context.Context())).value)
    }

    @Test fun cleanupRegisteredDuringInitCanUseRetainedLoadContext() {
        lateinit var retained: PluginContext
        var cleaned = false
        plugin.initialize = {
            plugin.cleanup.onCleanup {
                assertEquals(0, retained.closes)
                cleaned = true
            }
        }
        plugin.load = { context -> retained = context; Result.success(Unit) }
        PluginRootFunctionsExportsImpl.initPlugin()
        assertTrue(PluginRootFunctionsExportsImpl.onLoad(Context.Context()).isSuccess)
        assertTrue(PluginRootFunctionsExportsImpl.onUnload(Context.Context()).isSuccess)
        assertTrue(cleaned)
        assertEquals(1, retained.closes)
    }

    @Test fun failedFactoryDuringLoadClosesIncomingContextAndPreservesErrors() {
        val original = IllegalArgumentException("constructor")
        val closeError = IllegalStateException("context close")
        factoryFailure = original
        val context = Context.Context().also { it.closeFailure = closeError }
        assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onLoad(context))
        assertEquals(1, context.closes)
        assertSame(closeError, original.suppressedExceptions.single())
    }

    @Test fun failedFactoryDuringUnloadClosesIncomingContext() {
        val original = IllegalArgumentException("constructor")
        factoryFailure = original
        val context = Context.Context()
        assertLifecycleFailure(original, PluginRootFunctionsExportsImpl.onUnload(context))
        assertEquals(1, context.closes)
    }
}
