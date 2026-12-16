package integration

import org.pumpkinmc.plugin.*
import org.pumpkinmc.api.Command
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Inventory
import org.pumpkinmc.api.Logging
import org.pumpkinmc.api.Player
import org.pumpkinmc.api.Server
import org.pumpkinmc.api.World

/**
 * This plugin exercises tasks, events, commands and unload cleanup through the host.
 *
 * Assertions use the host logger so the runner can distinguish a completed callback
 * from a component that merely compiled. The remaining methods provide compile
 * coverage for helpers that need a player, mob or generated chunk.
 */
class ApiTestPlugin : PumpkinPlugin() {
    private var oneShots = 0
    private var repetitions = 0
    private var eventCalls = 0
    private var unloading = false
    private var cleaned = false

    override fun metadata() = PluginMetadata(
        name = "kotlin-api-tests",
        version = "0.1.0",
        authors = listOf("Pumpkin"),
        description = "Kotlin API host integration tests",
        dependencies = emptyList(),
        permissions = emptyList(),
    )

    private fun mark(value: String) = Logging.log(Logging.Level.INFO, "KOTLIN_TEST:$value")

    private fun verify(condition: Boolean, message: String) {
        if (!condition) {
            mark("FAIL:$message")
            error(message)
        }
    }

    override fun onLoad(context: Context.Context): Result<Unit> {
        tasks.afterTicks(2uL) {
            verify(!unloading && ++oneShots == 1, "one-shot callback repeated or ran after unload")
            mark("ONE_SHOT")
        }
        lateinit var repeating: ScheduledTask
        repeating = tasks.repeatEveryTicks(1uL) {
            verify(!unloading && repetitions < 3, "cancelled repeating callback ran")
            if (++repetitions == 3) {
                repeating.cancel()
                repeating.cancel()
                mark("REPEATING_CANCELLED")
            }
        }
        tasks.afterTicks(2uL) { verify(false, "cancelled one-shot callback ran") }.cancel()
        // Keep a pending task across unload to exercise automatic host cancellation.
        tasks.repeatEveryTicks(1uL) { verify(!unloading, "callback ran after unload") }

        // The typed form exercises the generated Events table through the real host.
        val listener = events.listen(context, Events.ServerTickEndEvent, blocking = true) { _, _ ->
            verify(!unloading, "event callback ran after unload")
            if (++eventCalls == 1) mark("EVENT")
        }
        // The peer plugin relays "inner" back here during the nested exchange. Anything else is echoed.
        ipc.onMessage { sender, message ->
            if (message.decodeToString() == "inner") "A-inner-reply:$sender".encodeToByteArray() else message
        }
        commands.register(context, listOf("kotlinipctest"), "Exercise IPC with the peer plugin", "kotlin.api.test") {
            executes { _, _, _ ->
                runIpcScenarios()
                Result.success(1)
            }
        }
        commands.register(context, listOf("kotlinipcunloaded"), "Check IPC after the peer unloads", "kotlin.api.test") {
            executes { _, _, _ ->
                expectIpcFailure("AFTER_UNLOAD", "kotlin-ipc-peer", "E", "Could not send a message to plugin")
                Result.success(1)
            }
        }
        cleanup.onCleanup {
            verify(!cleaned && unloading, "cleanup ran twice or before unload")
            cleaned = true
            listener.close()
            mark("CLEANUP")
        }

        commands.register(context, listOf("kotlinapitest"), "Check Kotlin API callbacks", "kotlin.api.test") {
            executes { _, _, _ ->
                verify(oneShots == 1 && repetitions == 3 && eventCalls > 0, "expected callbacks were not delivered")
                listener.close()
                listener.close()
                val previousEventCalls = eventCalls
                tasks.afterTicks(4uL) {
                    verify(eventCalls == previousEventCalls, "closed listener still ran")
                    verify(repetitions == 3 && oneShots == 1, "cancelled or completed callback ran again")
                    mark("LISTENER_CLOSED")
                }
                mark("COMMAND")
                Result.success(1)
            }
            literal("reload") {
                executes { _, _, _ -> Result.success(1) }
            }
            argument("value", Command.ArgumentType.String(Command.StringType.SINGLE_WORD)) {
                suggests { _, _, request -> commandSuggestions(request, emptyList()) }
                executes { _, _, _ -> Result.success(1) }
            }
        }
        mark("LOADED")
        return Result.success(Unit)
    }

    private fun op(code: Char, payload: ByteArray = ByteArray(0)) = byteArrayOf(code.code.toByte()) + payload

    private fun ipcMark(name: String) = Logging.log(Logging.Level.INFO, "KOTLIN_IPC:$name")

    private suspend fun expectIpcReply(name: String, recipient: String, message: ByteArray, expected: ByteArray) {
        val reply = ipc.send(recipient, message).getOrElse { error("IPC $name failed: ${it.message}") }
        verify(reply.contentEquals(expected), "IPC $name returned ${reply.size} bytes that differ from the expected ${expected.size}")
        ipcMark(name)
    }

    private suspend fun expectIpcFailure(name: String, recipient: String, opcode: String, reason: String, payload: ByteArray = ByteArray(0)) {
        val failure = ipc.send(recipient, op(opcode[0], payload)).exceptionOrNull()
        verify(failure is IpcException, "IPC $name should fail with an IpcException but was $failure")
        verify(reason in failure!!.message.orEmpty(), "IPC $name failure was '${failure.message}', expected it to contain '$reason'")
        ipcMark(name)
    }

    private suspend fun runIpcScenarios() {
        val peer = "kotlin-ipc-peer"
        expectIpcReply("ECHO", peer, op('E', "hello".encodeToByteArray()), "echo:kotlin-api-tests:hello".encodeToByteArray())
        val everyByte = ByteArray(256) { it.toByte() }
        expectIpcReply("BINARY", peer, op('R', everyByte), everyByte.reversedArray())
        expectIpcReply("EMPTY", peer, op('R'), ByteArray(0))
        val large = ByteArray(65536) { ((it * 31 + 7) and 0xFF).toByte() }
        expectIpcReply("LARGE", peer, op('R', large), large.reversedArray())
        expectIpcFailure("REJECTED", peer, "J", "nope")
        expectIpcFailure("THROWN", peer, "X", "could not handle the message")
        expectIpcFailure("UNKNOWN_OP", peer, "Z", "unknown op")
        expectIpcFailure("UNKNOWN_RECIPIENT", "no-such-plugin", "E", "Could not send a message to plugin")
        expectIpcFailure("SELF", "kotlin-api-tests", "E", "Could not send a message to plugin")
        expectIpcReply("NESTED", peer, op('N'), "relayed:A-inner-reply:kotlin-ipc-peer".encodeToByteArray())
        expectIpcReply("CLEARED", peer, op('C'), "cleared".encodeToByteArray())
        expectIpcFailure("NO_HANDLER", peer, "E", "has no message handler")
        ipcMark("DONE")
    }

    override fun onUnload(context: Context.Context): Result<Unit> {
        unloading = true
        mark("UNLOAD")
        return Result.success(Unit)
    }

    fun attachGoal(mob: World.Mob): AiGoalRegistration = aiGoals.attach(mob, 1u, object : AiGoal {
        override fun canStart(server: Server.Server, entity: World.Entity) = false
        override fun shouldContinue(server: Server.Server, entity: World.Entity) = false
        override fun start(server: Server.Server, entity: World.Entity) = Unit
        override fun tick(server: Server.Server, entity: World.Entity) = Unit
        override fun stop(server: Server.Server, entity: World.Entity) = Unit
    })

    fun installGenerator(world: World.World, generator: WorldGenerator) {
        worldGenerators.install(world, WorldGenerator { phase, chunk -> generator.generate(phase, chunk) })
    }

    fun visitInventory(player: Player.Player) {
        player.withInventory { playerInventory ->
            val selected = playerInventory.selectedHotbarSlot
            playerInventory.selectedHotbarSlot = selected
            playerInventory.withMainInventory { inventory ->
                inventory.withItem(0) { item -> if (item != null) Logging.log(Logging.Level.INFO, "Slot occupied") }
                inventory.forEachItem { slot, _ -> Logging.log(Logging.Level.INFO, "Occupied slot: $slot") }
            }
        }
    }

    fun clearSlot(inventory: Inventory.Inventory, slot: Int) {
        inventory.updateItem(slot) { null }
        inventory[slot] = null
        inventory[slot]?.use { Logging.log(Logging.Level.INFO, "Slot occupied") }
    }
}
