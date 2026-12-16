package org.pumpkinmc.api

object Server {
    class Server : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
}
object Context {
    class Context : AutoCloseable {
        var closes = 0
        var closeFailure: Throwable? = null
        override fun close() {
            closes++
            closeFailure?.let { throw it }
        }
    }
}
object Text {
    class TextComponent(val value: String) {
        companion object { fun text(value: String) = TextComponent(value) }
    }
}
object Command {
    class CommandSender : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
    class ConsumedArgs : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
    class SuggestionRequest(
        var input: String = "",
        var cursor: UInt = 0u,
        var start: UInt = 0u,
        var remaining: String = "",
    )
    class CommandSuggestions(var start: UInt = 0u, var length: UInt = 0u, var values: List<Any> = emptyList())
    sealed interface CommandError {
        class CommandFailed(val value: Text.TextComponent) : CommandError
    }
}
object Event {
    class Event : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
}
object Gametest {
    class VoidCallbackId(val id: UInt)
    class TestCallbackId(val id: UInt)
    class AsyncTestCallbackId(val id: UInt)
    class BlockPredicateCallbackId(val id: UInt)
    class EntityPredicateCallbackId(val id: UInt)
    class Test : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
}
interface GametestCallbacks {
    fun invokeVoid(callback: Gametest.VoidCallbackId)
    fun invokeTest(callback: Gametest.TestCallbackId, test: Gametest.Test)
    fun invokeAsyncTest(callback: Gametest.AsyncTestCallbackId, test: Gametest.Test)
    fun invokeBlockPredicate(callback: Gametest.BlockPredicateCallbackId, permutation: World.BlockState): Boolean
    fun invokeEntityPredicate(callback: Gametest.EntityPredicateCallbackId, entity: World.Entity): Boolean
}
object World {
    class BlockState
    class Entity : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
    class ChunkBuffer : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
    enum class GenerationPhase { TERRAIN }
}
interface Metadata {
    class PluginMetadata
    fun getMetadata(): PluginMetadata
}
object Scheduler {
    var nextId = 0u
    val cancelled = mutableListOf<UInt>()
    fun scheduleDelayedTask(handlerId: UInt, delayTicks: ULong): UInt = nextId++
    fun scheduleRepeatingTask(handlerId: UInt, delayTicks: ULong, periodTicks: ULong): UInt = nextId++
    fun cancelTask(taskId: UInt) { cancelled.add(taskId) }
}
interface PluginRootFunctions {
    interface Exports {
        fun initPlugin()
        fun onLoad(context: Context.Context): Result<Unit>
        fun onUnload(context: Context.Context): Result<Unit>
        suspend fun handleCommand(commandId: UInt, sender: Command.CommandSender, server: Server.Server, args: Command.ConsumedArgs): Result<Int>
        fun handleCommandSuggestion(handlerId: UInt, sender: Command.CommandSender, server: Server.Server, request: Command.SuggestionRequest): Command.CommandSuggestions
        fun handleEvent(eventId: UInt, server: Server.Server, event: Event.Event)
        fun handleTask(handlerId: UInt, server: Server.Server)
        suspend fun handleIpcMessage(sender: String, message: List<UByte>): Result<List<UByte>>
        fun handleAiGoalCanStart(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean
        fun handleAiGoalShouldContinue(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean
        fun handleAiGoalStart(goalId: UInt, server: Server.Server, entity: World.Entity)
        fun handleAiGoalTick(goalId: UInt, server: Server.Server, entity: World.Entity)
        fun handleAiGoalStop(goalId: UInt, server: Server.Server, entity: World.Entity)
        fun handleGeneratePhase(generatorId: UInt, phase: World.GenerationPhase, chunk: World.ChunkBuffer)
    }
}
