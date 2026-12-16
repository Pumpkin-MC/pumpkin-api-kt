package org.pumpkinmc.plugin

import org.pumpkinmc.api.Gametest
import org.pumpkinmc.api.GametestCallbacks
import org.pumpkinmc.api.World

/** Plugins registering GameTests implement [GametestCallbacks] alongside [PumpkinPlugin]. */
internal object GametestCallbacksImpl : GametestCallbacks {
    private fun callbacks() = requirePlugin() as? GametestCallbacks
        ?: error("A plugin registering GameTests must implement GametestCallbacks")

    override fun invokeVoid(callback: Gametest.VoidCallbackId) =
        guarded("invokeVoid", {}) { callbacks().invokeVoid(callback) }

    override fun invokeTest(callback: Gametest.TestCallbackId, test: Gametest.Test) =
        guarded("invokeTest", { closeQuietly(test) }) { callbacks().invokeTest(callback, test) }

    override fun invokeAsyncTest(callback: Gametest.AsyncTestCallbackId, test: Gametest.Test) =
        guarded("invokeAsyncTest", { closeQuietly(test) }) { callbacks().invokeAsyncTest(callback, test) }

    override fun invokeBlockPredicate(callback: Gametest.BlockPredicateCallbackId, permutation: World.BlockState) =
        guarded("invokeBlockPredicate", { false }) { callbacks().invokeBlockPredicate(callback, permutation) }

    override fun invokeEntityPredicate(callback: Gametest.EntityPredicateCallbackId, entity: World.Entity) =
        guarded("invokeEntityPredicate", { false }) { entity.use { callbacks().invokeEntityPredicate(callback, it) } }
}
