package org.pumpkinmc.plugin

import org.pumpkinmc.api.Command
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Server
import org.pumpkinmc.api.Text
import org.pumpkinmc.api.runtime.ComponentException

/**
 * Executes a command and returns its success count or a [commandFailure].
 *
 * Callbacks are `suspend` lambdas so they carry over to the async v0.2 ABI. Under v0.1 they
 * must finish without suspending; one that does is logged as a failure.
 *
 * Managed callbacks close the sender, server and consumed arguments on return.
 * Do not keep those handles for later use.
 */
typealias CommandExecutor = suspend (Command.CommandSender, Server.Server, Command.ConsumedArgs) -> Result<Int>
/**
 * Supplies suggestions for the command argument described by the request.
 *
 * Managed callbacks close the sender and server on return. Resources in returned
 * suggestions, such as tooltips, transfer to Pumpkin.
 */
typealias CommandSuggester = suspend (Command.CommandSender, Server.Server, Command.SuggestionRequest) -> Command.CommandSuggestions

/**
 * Builds command trees and connects their execution and suggestion callbacks.
 *
 * Start with [register], then add [CommandDefinition.literal] or
 * [CommandDefinition.argument] branches. The API assigns the handler IDs for you.
 * Direct WIT registrations must use IDs below `0x8000_0000u`.
 *
 * Pumpkin owns registered command trees. This WIT version has no command
 * unregister operation. Local callbacks are released when the plugin unloads.
 */
class PluginCommands internal constructor(
    private val host: CommandHost = WitCommandHost,
) {
    private val executors = HandlerRegistry<CommandExecutor>()
    private val suggesters = HandlerRegistry<CommandSuggester>()
    private var closed = false

    /**
     * Builds and registers a command with its names, permission and callbacks.
     *
     * The first name is the primary command. The rest are aliases. Use [configure]
     * to attach an executor to the root or build branches for subcommands and
     * arguments. Each `executes` or `suggests` call installs one callback for that node.
     *
     * The context remains yours. The completed command tree transfers to Pumpkin.
     * If construction or registration fails, the API releases its local callbacks
     * and any command resources it still owns.
     *
     * @param context plugin context used to register the command
     * @param names primary command name followed by aliases, without blank names or whitespace
     * @param description description displayed by Pumpkin
     * @param permission permission node required to execute the command
     * @param configure command tree and callback configuration
     * @throws IllegalArgumentException if [names] is empty or contains an invalid name
     * @throws IllegalStateException if the plugin unloads before registration finishes
     */
    fun register(
        context: Context.Context,
        names: List<String>,
        description: String,
        permission: String,
        configure: CommandDefinition.() -> Unit,
    ) {
        check(!closed) { "Cannot register commands after plugin unload." }
        require(names.isNotEmpty() && names.all { it.isNotBlank() && it.none(Char::isWhitespace) }) {
            "Command names must be nonempty and contain no whitespace."
        }
        val definition = CommandDefinition().apply(configure)
        // User configuration can reenter lifecycle code before any host resources are created.
        check(!closed) { "Cannot register commands after plugin unload." }
        val executionIds = mutableListOf<UInt>()
        val suggestionIds = mutableListOf<UInt>()
        try {
            host.command(names.toList(), description).use { command ->
                check(!closed) { "Plugin unloaded while constructing a command." }
                definition.executor?.let { executor ->
                    host.execute(command, executors.add(executor).also(executionIds::add))
                }
                definition.children.forEach { child ->
                    buildNode(child, executionIds, suggestionIds).use { host.then(command, it) }
                }
                check(!closed) { "Plugin unloaded while constructing a command." }
                host.register(context, command, permission)
            }
        } catch (failure: Throwable) {
            executionIds.forEach(executors::remove)
            suggestionIds.forEach(suggesters::remove)
            throw failure
        }
    }

    private fun buildNode(
        definition: CommandNodeDefinition,
        executionIds: MutableList<UInt>,
        suggestionIds: MutableList<UInt>,
    ): Command.CommandNode {
        check(!closed) { "Plugin unloaded while constructing a command." }
        val node = host.node(definition.name, definition.argumentType)
        try {
            check(!closed) { "Plugin unloaded while constructing a command." }
            definition.executor?.let { executor ->
                host.execute(node, executors.add(executor).also(executionIds::add))
            }
            check(!closed) { "Plugin unloaded while constructing a command." }
            definition.suggester?.let { suggester ->
                host.suggest(node, suggesters.add(suggester).also(suggestionIds::add))
            }
            definition.children.forEach { child ->
                buildNode(child, executionIds, suggestionIds).use { host.then(node, it) }
            }
            check(!closed) { "Plugin unloaded while constructing a command." }
            return node
        } catch (failure: Throwable) {
            try { node.close() } catch (cleanup: Throwable) {
                if (cleanup !== failure) failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    internal fun dispatchExecution(
        id: UInt,
        sender: Command.CommandSender,
        server: Server.Server,
        args: Command.ConsumedArgs,
        manual: (Command.CommandSender, Server.Server, Command.ConsumedArgs) -> Result<Int>,
    ): Result<Int> {
        if (!executors.wasAllocated(id)) return manual(sender, server, args)
        return sender.use {
            server.use {
                args.use {
                    val executor = executors[id]
                    if (executor == null) {
                        commandFailure(Command.CommandError.InvalidRequirement)
                    } else {
                        val result = try { runCallback { executor(sender, server, args) } } catch (failure: Throwable) {
                            Result.failure(failure)
                        }
                        val failure = result.exceptionOrNull()
                        // Generated exports require ComponentException containing the WIT error variant.
                        if (failure == null || failure is ComponentException && failure.value is Command.CommandError) {
                            result
                        } else {
                            commandFailure(Command.CommandError.CommandFailed(Text.TextComponent.text("Command execution failed.")))
                        }
                    }
                }
            }
        }
    }

    internal fun dispatchSuggestions(
        id: UInt,
        sender: Command.CommandSender,
        server: Server.Server,
        request: Command.SuggestionRequest,
        manual: (Command.CommandSender, Server.Server, Command.SuggestionRequest) -> Command.CommandSuggestions,
    ): Command.CommandSuggestions {
        if (!suggesters.wasAllocated(id)) return manual(sender, server, request)
        return sender.use {
            server.use {
                suggesters[id]?.let { runCallback { it(sender, server, request) } } ?: commandSuggestions(request, emptyList())
            }
        }
    }

    /**
     * Prevents new registrations and releases local execution and suggestion callbacks.
     *
     * Registered command trees remain owned by Pumpkin.
     */
    internal fun close() {
        closed = true
        executors.clear()
        suggesters.clear()
    }
}

/**
 * Use this configuration to define a command or one of its branches.
 *
 * Attach an executor with [executes], then nest [literal] and [argument] calls to
 * build the command's shape. There is no need to create WIT command nodes yourself.
 */
open class CommandDefinition internal constructor() {
    internal var executor: CommandExecutor? = null
    internal val children = mutableListOf<CommandNodeDefinition>()

    /**
     * Sets the action for this command branch.
     *
     * Return the success count with `Result.success`, or use [commandFailure] for a
     * WIT command error. Calling [executes] again replaces this branch's action.
     *
     * The sender, server and arguments are closed after the callback. Handles obtained
     * from their methods have their own ownership rules and may need to be closed.
     *
     * @param action callback to run when Pumpkin executes this branch
     */
    fun executes(action: CommandExecutor) { executor = action }

    /**
     * Adds a fixed command word, such as `reload`, below this branch.
     *
     * @param name word matched by the command parser
     * @param configure callbacks and child branches for this word
     * @throws IllegalArgumentException if [name] is blank or contains whitespace
     */
    fun literal(name: String, configure: CommandNodeDefinition.() -> Unit = {}) {
        add(name, null, configure)
    }

    /**
     * Adds an argument parsed according to [type] below this branch.
     *
     * The argument's [name] is the key used to read it from the consumed arguments.
     *
     * @param name argument key without blanks or whitespace
     * @param type WIT argument type used by Pumpkin's parser
     * @param configure callbacks, suggestions and child branches
     * @throws IllegalArgumentException if [name] is blank or contains whitespace
     */
    fun argument(name: String, type: Command.ArgumentType, configure: CommandNodeDefinition.() -> Unit = {}) {
        add(name, type, configure)
    }

    private fun add(name: String, type: Command.ArgumentType?, configure: CommandNodeDefinition.() -> Unit) {
        require(name.isNotBlank() && name.none(Char::isWhitespace)) { "Node names must be nonempty and contain no whitespace." }
        children += CommandNodeDefinition(name, type).apply(configure)
    }
}

/**
 * This node represents a literal or argument configured through [CommandDefinition].
 *
 * Argument nodes can provide completions with [suggests]. Execution and child
 * branches use the inherited configuration methods.
 */
class CommandNodeDefinition internal constructor(
    internal val name: String,
    internal val argumentType: Command.ArgumentType?,
) : CommandDefinition() {
    internal var suggester: CommandSuggester? = null

    /**
     * Sets the suggestion callback for this node.
     *
     * Use [commandSuggestions] to build a result for the request's argument range.
     * Calling [suggests] again replaces the callback. Sender and server handles are
     * closed on return. Tooltip handles in the result transfer to Pumpkin.
     *
     * @param action callback producing the available completions
     */
    fun suggests(action: CommandSuggester) { suggester = action }
}

/**
 * Returns a command failure that Pumpkin can receive through the WIT export.
 *
 * Use this from an executor when an argument, requirement or permission check
 * fails. Resources carried by [error] transfer to Pumpkin when the result is sent.
 *
 * @param error WIT command error describing the failure
 * @return a failed command result containing [error]
 */
fun commandFailure(error: Command.CommandError): Result<Int> = Result.failure(ComponentException(error))

/**
 * Builds suggestions that replace the request's current argument range.
 *
 * An empty [values] list means there are no completions. Tooltip handles in the
 * result transfer to Pumpkin when it is returned from a managed callback.
 *
 * @param request request supplied to the suggestion callback
 * @param values completions to offer
 * @return suggestions spanning the request's start position through its cursor
 * @throws IllegalArgumentException if the start position is after the cursor
 */
fun commandSuggestions(
    request: Command.SuggestionRequest,
    values: List<Command.CommandSuggestion>,
): Command.CommandSuggestions {
    require(request.start <= request.cursor) { "Suggestion start must not exceed the cursor." }
    return Command.CommandSuggestions(request.start, request.cursor - request.start, values)
}

internal interface CommandHost {
    fun command(names: List<String>, description: String): Command.Command
    fun node(name: String, type: Command.ArgumentType?): Command.CommandNode
    fun then(command: Command.Command, node: Command.CommandNode)
    fun then(parent: Command.CommandNode, node: Command.CommandNode)
    fun execute(command: Command.Command, id: UInt)
    fun execute(node: Command.CommandNode, id: UInt)
    fun suggest(node: Command.CommandNode, id: UInt)
    fun register(context: Context.Context, command: Command.Command, permission: String)
}

private object WitCommandHost : CommandHost {
    override fun command(names: List<String>, description: String) = Command.Command(names, description)
    override fun node(name: String, type: Command.ArgumentType?) =
        if (type == null) Command.CommandNode.literal(name) else Command.CommandNode.argument(name, type)
    override fun then(command: Command.Command, node: Command.CommandNode) = command.then(node)
    override fun then(parent: Command.CommandNode, node: Command.CommandNode) = parent.then(node)
    override fun execute(command: Command.Command, id: UInt) = command.executeWithHandlerId(id)
    override fun execute(node: Command.CommandNode, id: UInt) = node.executeWithHandlerId(id)
    override fun suggest(node: Command.CommandNode, id: UInt) = node.suggestWithHandlerId(id)
    override fun register(context: Context.Context, command: Command.Command, permission: String) = context.registerCommand(command, permission)
}
