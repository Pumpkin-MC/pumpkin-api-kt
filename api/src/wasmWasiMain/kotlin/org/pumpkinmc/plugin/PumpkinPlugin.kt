package org.pumpkinmc.plugin

import org.pumpkinmc.api.Command
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Metadata
import org.pumpkinmc.api.PluginRootFunctions
import org.pumpkinmc.api.Server
import org.pumpkinmc.api.Text
import org.pumpkinmc.api.World
import org.pumpkinmc.api.runtime.ComponentException

/** Load contexts remain valid until cleanup. Unload contexts close after cleanup. */
typealias PluginContext = Context.Context

/**
 * Extend this class to implement a Kotlin Pumpkin plugin.
 *
 * Provide [metadata] and use [onLoad] for registration and setup. Override the
 * callbacks your plugin needs. [tasks] manages scheduling and callback IDs for you.
 *
 * A callback that Pumpkin invokes without an implementation logs one error and returns
 * a harmless result: events pass through unchanged, commands fail, goals do not run and
 * suggestions are empty. An exception thrown from any callback is logged and handled the
 * same way, because letting it escape would trap and disable the whole plugin. Handles
 * passed to the failed callback are closed.
 */
abstract class PumpkinPlugin {

    /** Use these cleanup actions to release resources owned by this plugin. */
    val cleanup = PluginCleanup()

    private val loadContexts = mutableListOf<PluginContext>()
    private var resourcesClosed = false

    internal fun retainLoadContext(context: PluginContext) {
        check(!resourcesClosed) { "Cannot load a plugin after cleanup." }
        loadContexts.add(context)
    }

    internal fun closeManagedResources(): Result<Unit> {
        if (resourcesClosed) return Result.success(Unit)
        resourcesClosed = true
        events.close()
        commands.close()
        aiGoals.close()
        worldGenerators.close()
        ipc.close()
        var result = finishWithCleanup(tasks.close(), cleanup.close())
        val contexts = loadContexts.toList()
        loadContexts.clear()
        // Lifecycle contexts must outlive every user action, including initPlugin registrations.
        for (context in contexts) {
            result = finishWithCleanup(result, runCatching { context.close() })
        }
        return result
    }



    /** This helper manages command execution and suggestion callbacks. Manual command IDs must be below `0x8000_0000u`. */
    val commands = PluginCommands()
    /** This helper assigns callback IDs and dispatches custom world generation requests. */
    val worldGenerators = PluginWorldGenerators()

    internal val taskHandlers = HandlerRegistry<suspend (Server.Server) -> Unit>()
    internal val eventHandlers = HandlerRegistry<suspend (Server.Server, Event.Event) -> Event.Event>()

    /** Use this helper to message other plugins and answer messages sent to this one. */
    val ipc = PluginIpc()

    /** This helper dispatches event callbacks automatically and releases them when this plugin unloads. */
    val events = PluginEvents(eventHandlers)

    /** Closed listeners return the incoming event unchanged. Manual IDs retain their callback. */
    internal fun dispatchEvent(eventId: UInt, server: Server.Server, event: Event.Event): Event.Event =
        events.dispatch(eventId, server, event, ::handleEvent)

    /**
     * Use this scheduler to manage callbacks owned by your plugin.
     *
     * Tasks scheduled through this API are dispatched automatically and cleaned up
     * when they complete, are cancelled, or the plugin is unloaded.
     *
     * This scheduler reserves handler IDs from `0x8000_0000u` onward. Manual task
     * handlers must use IDs below that value.
     */
    val tasks = PluginTasks(taskHandlers)

    /** Dispatches managed tasks, ignores retired IDs, and falls back to manual handlers. */
    internal fun dispatchTask(handlerId: UInt, server: Server.Server) {
        tasks.dispatch(handlerId, server) { handleTask(handlerId, server) }
    }

    /** This helper manages callback IDs for custom mob goals. */
    val aiGoals = PluginAiGoals()

    /**
     * Returns this plugin's name, version and other metadata.
     *
     * Pumpkin may request metadata before [onLoad]. Keep this method independent
     * of resources created during loading.
     *
     * @return metadata describing this plugin
     */
    abstract fun metadata(): PluginMetadata

    /**
     * Pumpkin calls this method once when it initializes the component.
     *
     * Use [onLoad] for setup that needs a plugin context. The default does nothing.
     */
    open fun initPlugin() = Unit

    /**
     * Pumpkin calls this method when it loads the plugin.
     *
     * Register callbacks and prepare plugin state here. The default succeeds without
     * performing any setup.
     *
     * @param context context supplied for plugin registration and server access
     * @return success when setup completes, or a failure describing why loading failed
     */
    open fun onLoad(context: PluginContext): Result<Unit> = Result.success(Unit)

    /**
     * Pumpkin calls this method when it unloads the plugin.
     *
     * Finish saving state or releasing plugin-owned resources here. Managed cleanup
     * runs after this callback, even if it fails. The default succeeds.
     *
     * @param context context supplied for unloading
     * @return success when teardown completes, or a failure describing the problem
     */
    open fun onUnload(context: PluginContext): Result<Unit> = Result.success(Unit)

    /**
     * Handles a command registered directly through the WIT bindings.
     *
     * Use IDs below `0x8000_0000u` for manual registrations. This callback owns its
     * sender, server and argument handles. Release them when finished.
     *
     * @param commandId handler ID assigned by the registration
     * @param sender command sender
     * @param server server handling the command
     * @param args parsed arguments
     * @return the command's success count or a WIT-compatible command failure
     */
    open fun handleCommand(
        commandId: UInt,
        sender: Command.CommandSender,
        server: Server.Server,
        args: Command.ConsumedArgs,
    ): Result<Int> {
        closeQuietly(sender, server, args)
        reportUnhandledCallback("handleCommand")
        return Result.failure(ComponentException(unavailableCommand()))
    }

    /**
     * Supplies completions for a command registered directly through WIT.
     *
     * Manual IDs must be below `0x8000_0000u`. Release the sender and server handles
     * when finished. Resources in returned suggestions transfer to Pumpkin.
     *
     * @param handlerId suggestion handler ID assigned by the registration
     * @param sender sender requesting completions
     * @param server server handling the request
     * @param request input and argument range being completed
     * @return completions for the request's argument range
     */
    open fun handleCommandSuggestion(
        handlerId: UInt,
        sender: Command.CommandSender,
        server: Server.Server,
        request: Command.SuggestionRequest,
    ): Command.CommandSuggestions {
        closeQuietly(sender, server)
        reportUnhandledCallback("handleCommandSuggestion")
        return noSuggestions(request)
    }

    /**
     * Handles an event registered directly through the WIT bindings.
     *
     * Manual IDs must be below `0x8000_0000u`. Return the incoming event when no
     * changes are needed. The returned event's resources transfer to Pumpkin.
     * Release the server handle and any event resources you discard.
     *
     * @param eventId handler ID assigned by the registration
     * @param server server dispatching the event
     * @param event incoming event
     * @return the event to pass back to Pumpkin
     */
    open fun handleEvent(
        eventId: UInt,
        server: Server.Server,
        event: Event.Event,
    ): Event.Event {
        closeQuietly(server)
        reportUnhandledCallback("handleEvent")
        return event
    }

    /**
     * Runs a task registered directly through the scheduler bindings.
     *
     * Prefer [tasks] for automatic callback routing and cancellation. Direct
     * registrations must use IDs below `0x8000_0000u`. Higher IDs belong to managed
     * tasks. This manual callback owns the server handle and must release it.
     *
     * @param handlerId ID supplied when scheduling the task
     * @param server server executing the task
     */
    open fun handleTask(handlerId: UInt, server: Server.Server) {
        closeQuietly(server)
        reportUnhandledCallback("handleTask")
    }

    /**
     * Receives a message from another plugin and returns a reply.
     *
     * The default returns a failure indicating that this plugin does not receive
     * messages. Use a string-valued [ComponentException] for WIT-compatible failures.
     *
     * @param sender ID of the sending plugin
     * @param message message bytes
     * @return reply bytes, or a failure describing why the message could not be handled
     */
    open fun handleIpcMessage(sender: String, message: List<UByte>): Result<List<UByte>> =
        Result.failure(ComponentException("This plugin cannot receive messages."))

    /**
     * Checks whether a directly registered custom goal may start.
     *
     * Manual goal IDs must be below `0x8000_0000u`. This callback owns the server
     * and entity handles and must release them.
     *
     * @return `true` when the goal may start
     */
    open fun handleAiGoalCanStart(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean {
        closeQuietly(server, entity)
        reportUnhandledCallback("handleAiGoalCanStart")
        return false
    }

    /**
     * Checks whether a directly registered custom goal should continue.
     *
     * This manual callback owns the server and entity handles and must release them.
     *
     * @return `true` to keep the goal running
     */
    open fun handleAiGoalShouldContinue(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean {
        closeQuietly(server, entity)
        reportUnhandledCallback("handleAiGoalShouldContinue")
        return false
    }

    /**
     * Starts a directly registered custom goal.
     *
     * This manual callback owns the server and entity handles and must release them.
     */
    open fun handleAiGoalStart(goalId: UInt, server: Server.Server, entity: World.Entity) {
        closeQuietly(server, entity)
        reportUnhandledCallback("handleAiGoalStart")
    }

    /**
     * Updates a directly registered custom goal while it runs.
     *
     * This manual callback owns the server and entity handles and must release them.
     */
    open fun handleAiGoalTick(goalId: UInt, server: Server.Server, entity: World.Entity) {
        closeQuietly(server, entity)
        reportUnhandledCallback("handleAiGoalTick")
    }

    /**
     * Stops a directly registered custom goal.
     *
     * Release the goal's per-run state and the owned server and entity handles.
     */
    open fun handleAiGoalStop(goalId: UInt, server: Server.Server, entity: World.Entity) {
        closeQuietly(server, entity)
        reportUnhandledCallback("handleAiGoalStop")
    }

    /**
     * Generates a phase for a directly registered world generator.
     *
     * Manual generator IDs must be below `0x8000_0000u`. This callback owns the chunk
     * handle and must release it when finished. Custom generators replace the world's
     * terrain generator. Skipped phases do not receive automatic default generation.
     *
     * @param generatorId ID supplied when installing the generator
     * @param phase phase requested by Pumpkin
     * @param chunk buffer to update for this phase
     */
    open fun handleGeneratePhase(
        generatorId: UInt,
        phase: World.GenerationPhase,
        chunk: World.ChunkBuffer,
    ) {
        closeQuietly(chunk)
        reportUnhandledCallback("handleGeneratePhase")
    }
}

typealias PluginMetadata = Metadata.PluginMetadata

private var pluginInstance: PumpkinPlugin? = null

private fun requirePlugin(): PumpkinPlugin = pluginInstance ?: createPlugin().also {
    pluginInstance = it
}

private fun unavailableCommand(text: String = "This command is not available.") =
    Command.CommandError.CommandFailed(Text.TextComponent.text(text))

private fun noSuggestions(request: Command.SuggestionRequest) =
    Command.CommandSuggestions(request.start, request.cursor - request.start, emptyList())

/**
 * Runs an export body, turning any exception into a logged failure and a benign result.
 *
 * An exception that escapes an export traps the whole plugin instance. [recover] releases the
 * callback's handles and builds the result Pumpkin receives instead.
 */
private inline fun <T> guarded(callback: String, recover: () -> T, body: () -> T): T =
    try {
        body()
    } catch (failure: Throwable) {
        reportCallbackFailure(callback, failure)
        recover()
    }

private fun lifecycleResult(result: Result<Unit>): Result<Unit> {
    val failure = result.exceptionOrNull() ?: return result
    if (failure is ComponentException && failure.value is String) return result
    val message = if (failure is ComponentException) {
        failure.value?.toString() ?: "Plugin lifecycle callback failed."
    } else failure.message ?: failure.toString()
    return Result.failure(ComponentException(message).also { it.addSuppressed(failure) })
}

/**
 * This bridge implements the WIT exports used by the generated bindings. Plugin authors extend [PumpkinPlugin]
 * and configure pumpkin.pluginClass.
 * 
 * The generated bootstrap supplies the instance automatically.
 */
internal class PluginRootFunctionsExportsImpl {

    companion object : PluginRootFunctions.Exports {
        override fun initPlugin() {
            val plugin = requirePlugin()
            try {
                plugin.initPlugin()
            } catch (error: Throwable) {
                finishWithCleanup(Result.failure(error), plugin.closeManagedResources()).getOrThrow()
            }
        }

        override fun onLoad(context: PluginContext): Result<Unit> {
            val plugin = try {
                requirePlugin()
            } catch (failure: Throwable) {
                return lifecycleResult(finishWithCleanup(Result.failure(failure), runCatching { context.close() }))
            }
            val registered = runCatching { plugin.retainLoadContext(context) }
            if (registered.isFailure) {
                return lifecycleResult(finishWithCleanup(registered.map { Unit }, runCatching { context.close() }))
            }
            val loaded = runCatching {
                plugin.onLoad(context).getOrThrow()
            }
            return lifecycleResult(if (loaded.isFailure) {
                finishWithCleanup(loaded, plugin.closeManagedResources())
            } else loaded)
        }

        override fun onUnload(context: PluginContext): Result<Unit> {
            return lifecycleResult(runCatching {
                context.use {
                    val plugin = requirePlugin()
                    val unloaded = runCatching { plugin.onUnload(it).getOrThrow() }
                    finishWithCleanup(unloaded, plugin.closeManagedResources()).getOrThrow()
                }
            })
        }

        override fun handleCommand(
            commandId: UInt,
            sender: Command.CommandSender,
            server: Server.Server,
            args: Command.ConsumedArgs,
        ): Result<Int> = guarded(
            "handleCommand",
            recover = {
                closeQuietly(sender, server, args)
                Result.failure(ComponentException(unavailableCommand("Command execution failed.")))
            },
        ) {
            val plugin = requirePlugin()
            plugin.commands.dispatchExecution(commandId, sender, server, args) { s, world, consumed ->
                plugin.handleCommand(commandId, s, world, consumed)
            }
        }

        override fun handleEvent(eventId: UInt, server: Server.Server, event: Event.Event): Event.Event =
            guarded("handleEvent", recover = { closeQuietly(server); event }) {
                requirePlugin().dispatchEvent(eventId, server, event)
            }

        override fun handleCommandSuggestion(
            handlerId: UInt,
            sender: Command.CommandSender,
            server: Server.Server,
            request: Command.SuggestionRequest,
        ): Command.CommandSuggestions = guarded(
            "handleCommandSuggestion",
            recover = { closeQuietly(sender, server); noSuggestions(request) },
        ) {
            val plugin = requirePlugin()
            plugin.commands.dispatchSuggestions(handlerId, sender, server, request) { s, world, suggestion ->
                plugin.handleCommandSuggestion(handlerId, s, world, suggestion)
            }
        }

        override fun handleTask(handlerId: UInt, server: Server.Server) =
            guarded("handleTask", recover = { closeQuietly(server) }) {
                requirePlugin().dispatchTask(handlerId, server)
            }

        override fun handleIpcMessage(sender: String, message: List<UByte>): Result<List<UByte>> =
            guarded(
                "handleIpcMessage",
                recover = { Result.failure(ComponentException("The plugin failed while handling the message.")) },
            ) {
                val plugin = requirePlugin()
                plugin.ipc.dispatch(sender, message) { plugin.handleIpcMessage(sender, message) }
            }

        override fun handleAiGoalCanStart(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean =
            guarded("handleAiGoalCanStart", recover = { closeQuietly(server, entity); false }) {
                val plugin = requirePlugin()
                plugin.aiGoals.canStart(goalId, server, entity) {
                    plugin.handleAiGoalCanStart(goalId, server, entity)
                }
            }

        override fun handleAiGoalShouldContinue(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean =
            guarded("handleAiGoalShouldContinue", recover = { closeQuietly(server, entity); false }) {
                val plugin = requirePlugin()
                plugin.aiGoals.shouldContinue(goalId, server, entity) {
                    plugin.handleAiGoalShouldContinue(goalId, server, entity)
                }
            }

        override fun handleAiGoalStart(goalId: UInt, server: Server.Server, entity: World.Entity) =
            guarded("handleAiGoalStart", recover = { closeQuietly(server, entity) }) {
                val plugin = requirePlugin()
                plugin.aiGoals.start(goalId, server, entity) {
                    plugin.handleAiGoalStart(goalId, server, entity)
                }
            }

        override fun handleAiGoalTick(goalId: UInt, server: Server.Server, entity: World.Entity) =
            guarded("handleAiGoalTick", recover = { closeQuietly(server, entity) }) {
                val plugin = requirePlugin()
                plugin.aiGoals.tick(goalId, server, entity) {
                    plugin.handleAiGoalTick(goalId, server, entity)
                }
            }

        override fun handleAiGoalStop(goalId: UInt, server: Server.Server, entity: World.Entity) =
            guarded("handleAiGoalStop", recover = { closeQuietly(server, entity) }) {
                val plugin = requirePlugin()
                plugin.aiGoals.stop(goalId, server, entity) {
                    plugin.handleAiGoalStop(goalId, server, entity)
                }
            }

        override fun handleGeneratePhase(
            generatorId: UInt,
            phase: World.GenerationPhase,
            chunk: World.ChunkBuffer,
        ) = guarded("handleGeneratePhase", recover = { closeQuietly(chunk) }) {
            val plugin = requirePlugin()
            plugin.worldGenerators.dispatch(generatorId, phase, chunk) { generationPhase, buffer ->
                plugin.handleGeneratePhase(generatorId, generationPhase, buffer)
            }
        }
    }
}

/** This bridge implements the WIT metadata export used by the generated bindings. */
internal class MetadataImpl {
    companion object : Metadata {
        override fun getMetadata() = requirePlugin().metadata()
    }
}
