package org.pumpkinmc.api

/** These doubles provide the generated binding types used to test the world-generator helper without a host. */
interface World {
    enum class GenerationPhase { BIOMES, NOISE, SURFACE, FEATURES }
    class World : AutoCloseable {
        var closed = false
        fun setChunkGenerator(id: UInt) = Unit
        override fun close() { closed = true }
    }
    class ChunkBuffer : AutoCloseable {
        var drops = 0
        var closeFailure: Throwable? = null
        override fun close() {
            drops++
            closeFailure?.let { throw it }
        }
    }
}
