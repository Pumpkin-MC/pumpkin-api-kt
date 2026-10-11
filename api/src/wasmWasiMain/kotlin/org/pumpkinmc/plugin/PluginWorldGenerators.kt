package org.pumpkinmc.plugin

import org.pumpkinmc.api.World

/**
 * Generates a world's biomes, terrain, surface and features.
 *
 * [generate] is `suspend` so generators carry over to the async v0.2 ABI. Under v0.1 it must
 * finish without suspending.
 *
 * A custom generator replaces the world's terrain generator. It must supply the
 * phases its terrain needs. An empty callback does not run Pumpkin's default
 * terrain generation.
 */
interface WorldGenerator {
    /**
     * Generates [phase] into [chunk].
     *
     * The chunk handle is closed when this callback returns, including when it throws.
     * Keep any persistent generator state separately. Do not retain the chunk handle.
     *
     * @param phase generation phase requested by Pumpkin
     * @param chunk buffer to read and update for this phase
     */
    suspend fun generate(phase: World.GenerationPhase, chunk: World.ChunkBuffer)
}

/**
 * Creates a [WorldGenerator] from a lambda.
 *
 * This is a function rather than a `fun interface` because Kotlin's SAM conversion is not
 * reliable for interfaces whose single method is `suspend`.
 */
fun WorldGenerator(block: suspend (phase: World.GenerationPhase, chunk: World.ChunkBuffer) -> Unit): WorldGenerator =
    object : WorldGenerator {
        override suspend fun generate(phase: World.GenerationPhase, chunk: World.ChunkBuffer) = block(phase, chunk)
    }

/**
 * Installs custom world generators and routes their generation callbacks.
 *
 * Installed generators can outlive plugin unload because Pumpkin retains the
 * component through the world. Keep their state usable until the host releases
 * that component. Ordinary unload cleanup must not dispose of required state.
 */
class PluginWorldGenerators internal constructor(
    private val installGenerator: (World.World, UInt) -> Unit = { world, id -> world.setChunkGenerator(id) },
) {
    private val generators = HandlerRegistry<WorldGenerator>()
    private var closed = false

    /**
     * Installs [generator] as the terrain generator for [world].
     *
     * The world handle remains yours. Replacing a generator keeps the previous
     * callback available for requests already in flight. Both callbacks remain
     * available for as long as the component exists.
     *
     * This WIT version cannot detach a generator or restore the default, so there
     * is no removal handle. Direct WIT generator registrations must use IDs below
     * `0x8000_0000u`.
     *
     * @param world world whose terrain generator is being replaced
     * @param generator implementation for that world's generation phases
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun install(world: World.World, generator: WorldGenerator) {
        check(!closed) { "Cannot install world generators after plugin unload." }
        // The host can invoke generation before the installation call returns.
        val id = generators.add(generator)
        try {
            installGenerator(world, id)
        } catch (failure: Throwable) {
            generators.remove(id)
            throw failure
        }
    }

    internal fun dispatch(
        id: UInt,
        phase: World.GenerationPhase,
        chunk: World.ChunkBuffer,
        manual: (World.GenerationPhase, World.ChunkBuffer) -> Unit,
    ) {
        if (!generators.wasAllocated(id)) {
            manual(phase, chunk)
            return
        }
        chunk.use {
            val generator = checkNotNull(generators[id]) {
                "World generator $id is no longer available."
            }
            runCallback { generator.generate(phase, chunk) }
        }
    }

    /**
     * Prevents new installations while keeping installed generators callable.
     *
     * The host may still request chunks after plugin unload. Releasing those
     * callbacks here would break generation for worlds that retain the component.
     */
    internal fun close() {
        closed = true
    }
}
