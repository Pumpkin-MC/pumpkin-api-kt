package org.pumpkinmc.plugin

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.pumpkinmc.api.Command
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Logging
import org.pumpkinmc.api.Server
import org.pumpkinmc.api.runtime.ComponentException

class PluginCommandsTest {
    private class Host : CommandHost {
        val commands = mutableListOf<Command.Command>()
        val nodes = mutableListOf<Command.CommandNode>()
        val executions = mutableListOf<UInt>()
        val suggestions = mutableListOf<UInt>()
        var registerAction: () -> Unit = {}
        var nodeExecutionAction: () -> Unit = {}
        var nodeConstructionAction: (Command.CommandNode) -> Unit = {}
        override fun command(names: List<String>, description: String) = Command.Command(names, description).also(commands::add)
        override fun node(name: String, type: Command.ArgumentType?) = Command.CommandNode().also {
            nodes += it
            nodeConstructionAction(it)

        }
        override fun then(command: Command.Command, node: Command.CommandNode) = command.then(node)
        override fun then(parent: Command.CommandNode, node: Command.CommandNode) = parent.then(node)
        override fun execute(command: Command.Command, id: UInt) { executions += id }
        override fun execute(node: Command.CommandNode, id: UInt) { executions += id; nodeExecutionAction() }
        override fun suggest(node: Command.CommandNode, id: UInt) { suggestions += id }
        override fun register(context: Context.Context, command: Command.Command, permission: String) {
            command.transfer()
            registerAction()
        }
    }

    @BeforeTest fun resetLogs() {
        Logging.messages.clear()
        Logging.failure = null
    }

    private val context = Context.Context()
    private fun PluginCommands.run(id: UInt): Result<Int> = runBlocking {
        dispatchExecution(id, Command.CommandSender(), Server.Server(), Command.ConsumedArgs()) { _, _, _ ->
            error("Unexpected manual dispatch")
        }
    }

    @Test fun `callbacks exist during registration and resources transfer once`() {
        val host = Host()
        val commands = PluginCommands(host)
        host.registerAction = { assertEquals(7, commands.run(host.executions.single()).getOrThrow()) }
        commands.register(context, listOf("example", "alias"), "Example", "example.use") {
            literal("run") { executes { _, _, _ -> Result.success(7) } }
        }
        assertEquals(0, host.commands.single().drops)
        assertEquals(0, host.nodes.single().drops)
        assertTrue(context.owned)
        assertTrue(Logging.messages.isEmpty())
    }

    @Test fun `failed registration retires callbacks without reusing their IDs`() {
        val host = Host()
        val commands = PluginCommands(host)
        var invoked = false
        host.registerAction = { error("Registration failed") }
        assertFailsWith<IllegalStateException> {
            commands.register(context, listOf("first"), "", "") {
                executes { _, _, _ -> invoked = true; Result.success(1) }
            }
        }
        val retired = host.executions.single()
        assertTrue(commands.run(retired).isFailure)
        assertFalse(invoked)
        host.registerAction = {}
        commands.register(context, listOf("second"), "", "") {
            executes { _, _, _ -> Result.success(2) }
        }
        assertEquals(retired + 1u, host.executions.last())
        assertEquals(2, commands.run(host.executions.last()).getOrThrow())
    }

    @Test fun `construction failure drops resources and rolls back callbacks`() {
        val host = Host()
        val commands = PluginCommands(host)
        host.nodeExecutionAction = { error("Node setup failed") }
        assertFailsWith<IllegalStateException> {
            commands.register(context, listOf("example"), "", "") {
                executes { _, _, _ -> Result.success(1) }
                literal("child") { executes { _, _, _ -> Result.success(2) } }
            }
        }
        assertEquals(1, host.commands.single().drops)
        assertEquals(1, host.nodes.single().drops)
        assertTrue(host.executions.all { commands.run(it).isFailure })
    }

    @Test fun `construction failure preserves a failing drop as suppressed`() {
        val host = Host()
        val commands = PluginCommands(host)
        val original = IllegalStateException("Node setup failed")
        val cleanup = IllegalStateException("Node drop failed")
        host.nodeConstructionAction = { it.closeFailure = cleanup }
        host.nodeExecutionAction = { throw original }
        val failure = assertFailsWith<IllegalStateException> {
            commands.register(context, listOf("example"), "", "") {
                literal("child") { executes { _, _, _ -> Result.success(1) } }
            }
        }
        assertSame(original, failure)
        assertSame(cleanup, failure.suppressedExceptions.single())
    }

    @Test fun `unload during node construction cannot revive callbacks`() {
        val host = Host()
        val commands = PluginCommands(host)
        host.nodeConstructionAction = { commands.close() }
        assertFailsWith<IllegalStateException> {
            commands.register(context, listOf("example"), "", "") {
                executes { _, _, _ -> error("Retired callback") }
                literal("child") { executes { _, _, _ -> error("Revived callback") } }
            }
        }
        assertEquals(1, host.executions.size)
        assertTrue(commands.run(host.executions.single()).isFailure)
        assertEquals(1, host.nodes.single().drops)
    }

    @Test fun `a throwing executor logs once and closes all inputs`() = runBlocking<Unit> {
        val host = Host()
        val commands = PluginCommands(host)
        commands.register(context, listOf("example"), "", "") {
            executes { _, _, _ -> error("User callback failed") }
        }
        val sender = Command.CommandSender()
        val server = Server.Server()
        val args = Command.ConsumedArgs()
        val result = commands.dispatchExecution(host.executions.single(), sender, server, args) { _, _, _ -> error("Manual") }
        val error = assertIs<ComponentException>(result.exceptionOrNull())
        assertIs<Command.CommandError.CommandFailed>(error.value)
        assertEquals("ERROR: Plugin callback handleCommand failed: User callback failed", Logging.messages.single())
        assertEquals(listOf(1, 1, 1), listOf(sender.drops, server.drops, args.drops))
    }

    @Test fun `an unexpected failure returned by an executor is logged once`() {
        val host = Host()
        val commands = PluginCommands(host)
        commands.register(context, listOf("example"), "", "") {
            executes { _, _, _ -> Result.failure(IllegalStateException("Storage unavailable")) }
        }
        val failure = assertIs<ComponentException>(commands.run(host.executions.single()).exceptionOrNull())
        assertIs<Command.CommandError.CommandFailed>(failure.value)
        assertEquals("ERROR: Plugin callback handleCommand failed: Storage unavailable", Logging.messages.single())
    }

    @Test fun `typed command failures pass through without logging`() {
        val host = Host()
        val commands = PluginCommands(host)
        val expected = commandFailure(Command.CommandError.PermissionDenied)
        commands.register(context, listOf("example"), "", "") {
            executes { _, _, _ -> expected }
        }
        val result = commands.run(host.executions.single())
        assertSame(expected.exceptionOrNull(), result.exceptionOrNull())
        assertTrue(Logging.messages.isEmpty())
    }

    @Test fun `manual callbacks keep ownership and typed failures pass through`() = runBlocking<Unit> {
        val commands = PluginCommands(Host())
        val sender = Command.CommandSender()
        val server = Server.Server()
        val args = Command.ConsumedArgs()
        val expected = commandFailure(Command.CommandError.PermissionDenied)
        val result = commands.dispatchExecution(1u, sender, server, args) { s, world, consumed ->
            assertSame(sender, s); assertSame(server, world); assertSame(args, consumed)
            expected
        }
        assertSame(expected.exceptionOrNull(), result.exceptionOrNull())
        assertEquals(listOf(0, 0, 0), listOf(sender.drops, server.drops, args.drops))
    }

    @Test fun `suggestions use the requested span and unload retires both callback kinds`() {
        val host = Host()
        val commands = PluginCommands(host)
        val request = Command.SuggestionRequest("example tr", 10u, 8u, "tr")
        commands.register(context, listOf("example"), "", "") {
            argument("enabled", Command.ArgumentType.Bool) {
                executes { _, _, _ -> Result.success(1) }
                suggests { _, _, r -> commandSuggestions(r, listOf(Command.CommandSuggestion("true", null))) }
            }
        }
        val sender = Command.CommandSender()
        val server = Server.Server()
        val result = commands.dispatchSuggestions(host.suggestions.single(), sender, server, request) { _, _, _ -> error("Manual") }
        assertEquals(8u, result.start)
        assertEquals(2u, result.length)
        assertEquals("true", result.values.single().value)
        assertEquals(listOf(1, 1), listOf(sender.drops, server.drops))
        commands.close()
        assertTrue(commands.run(host.executions.single()).isFailure)
        val late = commands.dispatchSuggestions(host.suggestions.single(), Command.CommandSender(), Server.Server(), request) { _, _, _ -> error("Manual") }
        assertTrue(late.values.isEmpty())
        assertFailsWith<IllegalStateException> { commands.register(context, listOf("late"), "", "") {} }
    }

    @Test fun `unload during configuration prevents host registration`() {
        val host = Host()
        val commands = PluginCommands(host)
        assertFailsWith<IllegalStateException> {
            commands.register(context, listOf("example"), "", "") { commands.close() }
        }
        assertTrue(host.commands.isEmpty())
    }
}
