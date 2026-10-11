package org.pumpkinmc.plugin

import org.pumpkinmc.api.Command
import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Server
import org.pumpkinmc.api.World

// Narrow helper doubles let this project test the production bridge after integration.
// Each actual helper's callback/ownership behavior has a separate test suite.
class PluginEvents internal constructor(
    handlers: HandlerRegistry<suspend (Server.Server, Event.Event) -> Event.Event>,
) {
    var closes = 0
    var dispatches = 0
    internal fun close() { closes++ }
    internal fun dispatch(id: UInt, server: Server.Server, event: Event.Event,
        manual: (UInt, Server.Server, Event.Event) -> Event.Event): Event.Event {
        dispatches++
        return manual(id, server, event)
    }
}

class PluginCommands internal constructor() {
    var closes = 0
    var executions = 0
    var suggestions = 0
    internal fun close() { closes++ }
    internal fun dispatchExecution(id: UInt, sender: Command.CommandSender, server: Server.Server,
        args: Command.ConsumedArgs,
        manual: (Command.CommandSender, Server.Server, Command.ConsumedArgs) -> Result<Int>): Result<Int> {
        executions++
        return manual(sender, server, args)
    }
    internal fun dispatchSuggestions(id: UInt, sender: Command.CommandSender, server: Server.Server,
        request: Command.SuggestionRequest,
        manual: (Command.CommandSender, Server.Server, Command.SuggestionRequest) -> Command.CommandSuggestions): Command.CommandSuggestions {
        suggestions++
        return manual(sender, server, request)
    }
}

class PluginAiGoals internal constructor() {
    var closes = 0
    var conditions = 0
    var actions = 0
    internal fun close() { closes++ }
    internal fun canStart(id: UInt, server: Server.Server, entity: World.Entity, manual: () -> Boolean): Boolean {
        conditions++
        return manual()
    }
    internal fun shouldContinue(id: UInt, server: Server.Server, entity: World.Entity, manual: () -> Boolean): Boolean {
        conditions++
        return manual()
    }
    internal fun start(id: UInt, server: Server.Server, entity: World.Entity, manual: () -> Unit) {
        actions++
        manual()
    }
    internal fun tick(id: UInt, server: Server.Server, entity: World.Entity, manual: () -> Unit) {
        actions++
        manual()
    }
    internal fun stop(id: UInt, server: Server.Server, entity: World.Entity, manual: () -> Unit) {
        actions++
        manual()
    }
}

class PluginWorldGenerators internal constructor() {
    var closes = 0
    var dispatches = 0
    internal fun close() { closes++ }
    internal fun dispatch(id: UInt, phase: World.GenerationPhase, chunk: World.ChunkBuffer,
        manual: (World.GenerationPhase, World.ChunkBuffer) -> Unit) {
        dispatches++
        manual(phase, chunk)
    }
}

class PluginIpc internal constructor() {
    var closes = 0
    internal fun close() { closes++ }
    internal fun dispatch(sender: String, message: List<UByte>, manual: () -> Result<List<UByte>>): Result<List<UByte>> = manual()
}
