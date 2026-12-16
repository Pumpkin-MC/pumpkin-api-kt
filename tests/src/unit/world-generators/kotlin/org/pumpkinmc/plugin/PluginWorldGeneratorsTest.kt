package org.pumpkinmc.plugin

import kotlin.test.*
import org.pumpkinmc.api.World

class PluginWorldGeneratorsTest {
    private val world = World.World()
    private fun PluginWorldGenerators.generate(id: UInt, chunk: World.ChunkBuffer = World.ChunkBuffer()) =
        dispatch(id, World.GenerationPhase.NOISE, chunk) { _, _ -> error("Unexpected manual dispatch") }

    @Test fun `callback is installed before synchronous host invocation and chunk is closed`() {
        var calls = 0
        val chunk = World.ChunkBuffer()
        lateinit var generators: PluginWorldGenerators
        generators = PluginWorldGenerators { installedWorld, id ->
            assertSame(world, installedWorld)
            assertEquals(0x8000_0000u, id)
            generators.generate(id, chunk)
        }
        generators.install(world, WorldGenerator { phase, buffer ->
            assertEquals(World.GenerationPhase.NOISE, phase)
            assertSame(chunk, buffer)
            assertEquals(0, buffer.drops)
            calls++
        })
        assertEquals(1, calls)
        assertEquals(1, chunk.drops)
        assertFalse(world.closed)
    }

    @Test fun `replacement keeps old callback available for queued generation`() {
        val ids = mutableListOf<UInt>()
        val calls = mutableListOf<String>()
        val generators = PluginWorldGenerators { _, id -> ids += id }
        generators.install(world, WorldGenerator { _, _ -> calls += "old" })
        generators.install(world, WorldGenerator { _, _ -> calls += "new" })
        assertEquals(ids[0] + 1u, ids[1])
        generators.generate(ids[0])
        generators.generate(ids[1])
        assertEquals(listOf("old", "new"), calls)
    }

    @Test fun `installation failure retires the ID and next install does not reuse it`() {
        val ids = mutableListOf<UInt>()
        val original = IllegalStateException("Host installation failed")
        var fail = true
        var calls = 0
        val generators = PluginWorldGenerators { _, id ->
            ids += id
            if (fail) throw original
        }
        val caught = assertFailsWith<IllegalStateException> {
            generators.install(world, WorldGenerator { _, _ -> calls++ })
        }
        assertSame(original, caught)
        val late = World.ChunkBuffer()
        assertFailsWith<IllegalStateException> { generators.generate(ids.single(), late) }
        assertEquals(1, late.drops)
        assertEquals(0, calls)
        fail = false
        generators.install(world, WorldGenerator { _, _ -> calls++ })
        assertEquals(ids[0] + 1u, ids[1])
        generators.generate(ids[1])
        assertEquals(1, calls)
    }

    @Test fun `callback failure still closes chunk and preserves drop failure`() {
        var id = 0u
        val generators = PluginWorldGenerators { _, installedId -> id = installedId }
        val original = IllegalStateException("Generator failed")
        val cleanup = IllegalArgumentException("Chunk drop failed")
        generators.install(world, WorldGenerator { _, _ -> throw original })
        val chunk = World.ChunkBuffer().apply { closeFailure = cleanup }
        val caught = assertFailsWith<IllegalStateException> { generators.generate(id, chunk) }
        assertSame(original, caught)
        assertSame(cleanup, caught.suppressedExceptions.single())
        assertEquals(1, chunk.drops)
    }

    @Test fun `manual callback retains chunk ownership`() {
        val generators = PluginWorldGenerators { _, _ -> error("Unexpected install") }
        val chunk = World.ChunkBuffer()
        var invoked = false
        generators.dispatch(1u, World.GenerationPhase.SURFACE, chunk) { phase, buffer ->
            assertEquals(World.GenerationPhase.SURFACE, phase)
            assertSame(chunk, buffer)
            invoked = true
        }
        assertTrue(invoked)
        assertEquals(0, chunk.drops)
    }

    @Test fun `unload rejects installation but installed generators still service retained host references`() {
        var id = 0u
        var calls = 0
        val generators = PluginWorldGenerators { _, installedId -> id = installedId }
        generators.install(world, WorldGenerator { _, _ -> calls++ })
        generators.close()
        generators.close()
        val chunk = World.ChunkBuffer()
        generators.generate(id, chunk)
        assertEquals(1, calls)
        assertEquals(1, chunk.drops)
        assertFailsWith<IllegalStateException> { generators.install(world, WorldGenerator { _, _ -> }) }
    }

    @Test fun `unload during successful installation retains the installed callback`() {
        var id = 0u
        var calls = 0
        lateinit var generators: PluginWorldGenerators
        generators = PluginWorldGenerators { _, installedId ->
            id = installedId
            generators.close()
        }
        generators.install(world, WorldGenerator { _, _ -> calls++ })
        generators.generate(id)
        assertEquals(1, calls)
        assertFailsWith<IllegalStateException> { generators.install(world, WorldGenerator { _, _ -> }) }
    }
}
