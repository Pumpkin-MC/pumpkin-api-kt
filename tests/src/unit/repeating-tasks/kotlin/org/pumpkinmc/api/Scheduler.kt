package org.pumpkinmc.api

// These JVM stand-ins represent the generated WIT types. Tests inject every host operation.
object Server {
    class Server : AutoCloseable {
        var closes = 0
        var closeFailure: Throwable? = null
        override fun close() {
            closes++
            closeFailure?.let { throw it }
        }
    }
}

object Scheduler {
    fun scheduleDelayedTask(handlerId: UInt, delayTicks: ULong): UInt = error("Unexpected host call")
    fun scheduleRepeatingTask(handlerId: UInt, delayTicks: ULong, periodTicks: ULong): UInt =
        error("Unexpected host call")
    fun cancelTask(taskId: UInt): Unit = error("Unexpected host call")
}
