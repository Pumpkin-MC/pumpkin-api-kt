package org.pumpkinmc.plugin

import org.pumpkinmc.api.Server

private class FakeScheduler {
    val handlers = HandlerRegistry<suspend (Server.Server) -> Unit>()
    var server = Server.Server()
        private set
    val cancelled = mutableListOf<UInt>()
    val registrations = mutableListOf<Triple<UInt, ULong, ULong?>>()
    var duringSchedule: ((UInt) -> Unit)? = null
    var duringCancel: (() -> Unit)? = null
    var schedulingFailure: Throwable? = null
    var cancelFailure: Throwable? = null
    private var nextTaskId = 1u
    val tasks = PluginTasks(
        handlers,
        scheduleDelayed = { handlerId, delay -> schedule(handlerId, delay, null) },
        scheduleRepeating = { handlerId, delay, period -> schedule(handlerId, delay, period) },
        cancelScheduled = { taskId ->
            cancelled += taskId
            duringCancel?.invoke()
            cancelFailure?.let { throw it }
        },
    )

    private fun schedule(handlerId: UInt, delay: ULong, period: ULong?): UInt {
        registrations += Triple(handlerId, delay, period)
        duringSchedule?.invoke(handlerId)
        schedulingFailure?.let { throw it }
        return nextTaskId++
    }

    fun fire(id: UInt = registrations.last().first) {
        server = Server.Server()
        tasks.dispatch(id, server) { error("Unexpected manual dispatch") }
    }
}

class PluginTasksTest {
    @org.junit.jupiter.api.TestFactory
    fun lifecycleChecks(): List<org.junit.jupiter.api.DynamicTest> {
        val cases = mutableListOf<org.junit.jupiter.api.DynamicTest>()
        fun test(name: String, action: () -> Unit) {
            cases += org.junit.jupiter.api.DynamicTest.dynamicTest(name) { action() }
        }

        test("repeats, keeps server, defaults delay to period") {
            val host = FakeScheduler()
            var count = 0
            host.tasks.repeatEveryTicks(10uL) { check(it === host.server); count++ }
            check(host.registrations.single().let { it.second == 10uL && it.third == 10uL })
            repeat(3) { host.fire() }
            check(count == 3)
        }
        test("explicit zero delay supports immediate callback") {
            val host = FakeScheduler()
            var count = 0
            host.duringSchedule = { host.fire(it) }
            val task = host.tasks.repeatEveryTicks(5uL, 0uL) { count++ }
            check(count == 1 && host.registrations.single().second == 0uL)
            host.fire()
            check(count == 2)
            task.cancel()
        }
        test("zero period is rejected without registering") {
            val host = FakeScheduler()
            check(runCatching { host.tasks.repeatEveryTicks(0uL) {} }.exceptionOrNull() is IllegalArgumentException)
            check(host.registrations.isEmpty() && host.handlers[0x8000_0000u] == null)
        }
        test("cancellation ignores late callbacks and is idempotent") {
            val host = FakeScheduler()
            var count = 0
            val task = host.tasks.repeatEveryTicks(1uL) { count++ }
            host.fire()
            task.cancel()
            task.cancel()
            host.fire()
            check(count == 1 && host.cancelled == listOf(1u))
        }
        test("cancellation from action stops subsequent runs") {
            val host = FakeScheduler()
            var count = 0
            lateinit var task: ScheduledTask
            task = host.tasks.repeatEveryTicks(1uL) { count++; task.cancel() }
            host.fire()
            host.fire()
            check(count == 1 && host.cancelled == listOf(1u))
        }
        test("synchronous reentry while running is ignored") {
            val host = FakeScheduler()
            var count = 0
            host.tasks.repeatEveryTicks(1uL) { count++; host.fire() }
            host.fire()
            host.fire()
            check(count == 2)
        }
        test("cancellation retires before reentry and host failure") {
            val host = FakeScheduler()
            var count = 0
            val task = host.tasks.repeatEveryTicks(1uL) { count++ }
            host.duringCancel = { host.fire() }
            val failure = IllegalStateException("cancel failed")
            host.cancelFailure = failure
            check(runCatching { task.cancel() }.exceptionOrNull() === failure)
            task.cancel()
            check(count == 0 && host.cancelled == listOf(1u))
        }
        test("action failure does not cancel repeating callback") {
            val host = FakeScheduler()
            var count = 0
            host.tasks.repeatEveryTicks(1uL) { count++; error("callback failed") }
            repeat(2) { check(runCatching { host.fire() }.isFailure) }
            check(count == 2 && host.cancelled.isEmpty())
        }
        test("scheduling failure retires the callback") {
            val host = FakeScheduler()
            host.schedulingFailure = IllegalStateException("schedule failed")
            check(runCatching { host.tasks.repeatEveryTicks(1uL) {} }.isFailure)
            val id = host.registrations.single().first
            check(host.handlers[id] == null && host.handlers.wasAllocated(id))
        }
        test("unload during immediate callback cancels returned host task") {
            val host = FakeScheduler()
            var count = 0
            host.duringSchedule = { host.fire(it) }
            host.tasks.repeatEveryTicks(1uL, 0uL) { count++; host.tasks.close().getOrThrow() }
            host.fire()
            check(count == 1 && host.cancelled == listOf(1u))
        }
        test("unload cancels one-shot and repeating tasks and rejects new tasks") {
            val host = FakeScheduler()
            host.tasks.afterTicks(10uL) { error("retired") }
            host.tasks.repeatEveryTicks(1uL) { error("retired") }
            host.tasks.close().getOrThrow()
            host.tasks.close().getOrThrow()
            host.registrations.forEach { host.fire(it.first) }
            check(host.cancelled == listOf(1u, 2u))
            check(runCatching { host.tasks.afterTicks(1uL) {} }.isFailure)
            check(runCatching { host.tasks.repeatEveryTicks(1uL) {} }.isFailure)
        }
        test("unload attempts all cancellations when one fails") {
            val host = FakeScheduler()
            host.tasks.repeatEveryTicks(1uL) {}
            host.tasks.repeatEveryTicks(2uL) {}
            host.cancelFailure = IllegalStateException("cancel failed")
            check(host.tasks.close().isFailure)
            check(host.cancelled == listOf(1u, 2u))
            host.registrations.forEach { check(host.handlers[it.first] == null) }
        }
        test("cancelled handler IDs are never reused") {
            val host = FakeScheduler()
            val task = host.tasks.repeatEveryTicks(1uL) {}
            val retiredId = host.registrations.last().first
            task.cancel()
            var count = 0
            host.tasks.repeatEveryTicks(1uL) { count++ }
            check(host.registrations.last().first != retiredId)
            host.fire(retiredId)
            check(count == 0)
        }
        test("one-shot still runs only once with reentry") {
            val host = FakeScheduler()
            var count = 0
            host.duringSchedule = { host.fire(it) }
            val task = host.tasks.afterTicks(0uL) { count++; host.fire() }
            host.fire()
            task.cancel()
            check(count == 1 && host.cancelled.isEmpty())
        }
        test("managed and retired callbacks close each incoming owned server") {
            val host = FakeScheduler()
            val task = host.tasks.repeatEveryTicks(1uL) {}
            host.fire()
            check(host.server.closes == 1)
            task.cancel()
            host.fire()
            check(host.server.closes == 1)
        }
        test("manual callback keeps its existing resource ownership") {
            val host = FakeScheduler()
            val server = Server.Server()
            var called = false
            host.tasks.dispatch(1u, server) { called = true }
            check(called && server.closes == 0)
        }
        test("callback failure remains primary if owned server close fails") {
            val host = FakeScheduler()
            val failure = IllegalStateException("callback failed")
            host.tasks.repeatEveryTicks(1uL) { throw failure }
            val server = Server.Server().apply { closeFailure = IllegalStateException("close failed") }
            val id = host.registrations.single().first
            check(runCatching { host.tasks.dispatch(id, server) {} }.exceptionOrNull() === failure)
            check(server.closes == 1 && failure.suppressed.size == 1)
        }
        return cases
    }
}
