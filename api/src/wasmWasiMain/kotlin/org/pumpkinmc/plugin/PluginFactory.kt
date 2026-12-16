package org.pumpkinmc.plugin

/**
 * The Gradle plugin replaces this factory with a call to your plugin constructor.
 */
internal fun createPlugin(): PumpkinPlugin = error(
    "No plugin class is configured. Set pumpkin.pluginClass in build.gradle.kts.",
)
