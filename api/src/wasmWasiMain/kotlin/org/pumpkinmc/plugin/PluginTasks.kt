package org.pumpkinmc.plugin

import org.pumpkinmc.api.Scheduler
import org.pumpkinmc.api.Server

/**
 * Schedules callbacks in game ticks and keeps track of them for this plugin.
 *
 * Callbacks are `suspend` lambdas so they carry over to the async v0.2 ABI. Under v0.1 they
 * must finish without suspending; one that does is logged as a failure.
 *
 * Use [afterTicks] for a one-off action and [repeatEveryTicks] for a repeating one.
 * Keep the returned [ScheduledTask] when you want to cancel it early. Pending tasks
 * are also cancelled when the plugin unloads.
 *
 * The API assigns callback IDs from `0x8000_0000u` upward. IDs are never reused,
 * so a late callback cannot accidentally run a different task. Direct scheduler
 * registrations must use IDs below that range.
 */
class PluginTasks internal constructor(
    private val handlers: HandlerRegistry<suspend (Server.Server) -> Unit>,
    private val scheduleDelayed: (UInt, ULong) -> UInt = Scheduler::scheduleDelayedTask,
    private val scheduleRepeating: (UInt, ULong, ULong) -> UInt = Scheduler::scheduleRepeatingTask,
    private val cancelScheduled: (UInt) -> Unit = Scheduler::cancelTask,
) {
    private val activeTasks = mutableMapOf<UInt, ScheduledTask>()
    private var closed = false

    /** Closes owned callback resources for managed and retired task IDs. */
    internal fun dispatch(handlerId: UInt, server: Server.Server, manual: () -> Unit) {
        val handler = handlers[handlerId]
        if (handler == null && !handlers.wasAllocated(handlerId)) {
            manual()
        } else {
            server.use { if (handler != null) runCallback { handler(it) } }
        }
    }

    /**
     * Runs [action] once after [delayTicks] game ticks.
     *
     * The callback is removed before your action starts, even if the action throws.
     * Cancelling its handle before execution prevents the action from running.
     * Cancelling during or after execution has no effect.
     *
     * @param delayTicks number of game ticks to wait before running [action]
     * @param action action to execute once the delay has elapsed
     * @return a handle that may be used to cancel the pending task
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun afterTicks(delayTicks: ULong, action: suspend (Server.Server) -> Unit): ScheduledTask {
        check(!closed) { "Cannot schedule tasks after plugin unload" }
        var handlerId = 0u
        var finished = false

        // Register before calling the host so an immediate callback can find the handler.
        handlerId = handlers.add { server ->
            if (!finished) {
                // Retire the handler before user code runs, even if that code throws or reenters.
                finished = true
                handlers.remove(handlerId)
                activeTasks.remove(handlerId)
                action(server)
            }
        }

        // Pumpkin's task ID is for cancellation. Our handler ID is for callback dispatch.
        val taskId = try {
            scheduleDelayed(handlerId, delayTicks)
        } catch (failure: Throwable) {
            // Don't keep a callback for a task that failed to schedule.
            finished = true
            handlers.remove(handlerId)
            throw failure
        }

        val task = ScheduledTask {
            if (!finished) {
                // Mark it finished before calling the host, which may reenter the plugin.
                finished = true
                activeTasks.remove(handlerId)
                try {
                    cancelScheduled(taskId)
                } finally {
                    handlers.remove(handlerId)
                }
            }
        }

        // The action may have already run during the scheduling call.
        if (!finished) {
            if (closed) {
                task.cancel()
            } else {
                activeTasks[handlerId] = task
            }
        }

        return task
    }

    /**
     * Runs [action] every [periodTicks] game ticks after an initial [delayTicks].
     *
     * Omit [delayTicks] to wait one period, or pass `0uL` to start without an initial
     * delay. The callback stays registered until cancellation or plugin unload.
     *
     * ```kotlin
     * val heartbeat = tasks.repeatEveryTicks(20uL) { server ->
     *     // Update plugin state once every 20 ticks.
     * }
     * heartbeat.cancel()
     * ```
     *
     * Cancellation prevents future calls but does not interrupt a running action.
     * A nested call to the same action is skipped while it is already running.
     * An action that throws stays registered for later runs.
     *
     * @param periodTicks positive number of ticks between runs
     * @param delayTicks number of ticks before the first run, defaulting to one period
     * @param action action to execute once the delay has elapsed
     * @return a handle for stopping future runs
     * @throws IllegalArgumentException if [periodTicks] is zero
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun repeatEveryTicks(
        periodTicks: ULong,
        delayTicks: ULong = periodTicks,
        action: suspend (Server.Server) -> Unit,
    ): ScheduledTask {
        check(!closed) { "Cannot schedule tasks after plugin unload" }
        require(periodTicks > 0uL) { "Repeating task period must be greater than zero" }

        var handlerId = 0u
        var finished = false
        var running = false
        handlerId = handlers.add { server ->
            if (!finished && !closed && !running) {
                running = true
                try {
                    action(server)
                } finally {
                    running = false
                }
            }
        }

        val taskId = try {
            scheduleRepeating(handlerId, delayTicks, periodTicks)
        } catch (failure: Throwable) {
            finished = true
            handlers.remove(handlerId)
            throw failure
        }

        val task = ScheduledTask {
            if (!finished) {
                // Retire first: cancellation can synchronously call back into the plugin.
                finished = true
                activeTasks.remove(handlerId)
                handlers.remove(handlerId)
                cancelScheduled(taskId)
            }
        }

        // An immediate callback may have unloaded the plugin before we received the task ID.
        if (closed) {
            task.cancel()
        } else {
            activeTasks[handlerId] = task
        }
        return task
    }

    /**
     * Prevents new tasks, releases callbacks and attempts to cancel every pending task.
     *
     * Cancellation failures do not prevent the remaining tasks from being cancelled.
     * @return the first failure, with later failures attached as suppressed exceptions
     */
    internal fun close(): Result<Unit> {
        if (closed) return Result.success(Unit)
        closed = true

        val remaining = activeTasks.values.toList()

        activeTasks.clear()

        handlers.clear()

        var failure: Throwable? = null

        for (task in remaining) {
            try {
                task.cancel()
            } catch (error: Throwable) {
                val previous = failure
                if (previous == null) {
                    failure = error
                } else if (previous !== error) {
                    previous.addSuppressed(error)
                }
            }
        }

        return failure?.let { Result.failure(it) } ?: Result.success(Unit)
    }
}
