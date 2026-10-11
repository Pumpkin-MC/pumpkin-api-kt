package org.pumpkinmc.plugin

internal lateinit var factoryPlugin: PumpkinPlugin
internal var factoryFailure: Throwable? = null
internal fun createPlugin(): PumpkinPlugin {
    factoryFailure?.let { throw it }
    return factoryPlugin
}
