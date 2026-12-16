import kotlin.test.Test

class WasmHostTest {
    @Test
    fun callbacksCancellationAndUnloadRunThroughTheHost() {
        PumpkinHost().run {
            await("KOTLIN_TEST:ONE_SHOT")
            await("KOTLIN_TEST:REPEATING_CANCELLED")
            await("KOTLIN_TEST:EVENT")
            command("kotlinapitest")
            await("KOTLIN_TEST:COMMAND")
            await("KOTLIN_TEST:LISTENER_CLOSED")
            command("plugin unload kotlin-api-tests")
            await("KOTLIN_TEST:UNLOAD")
            await("KOTLIN_TEST:CLEANUP")
            // Pumpkin runs cleanup but retains plugins with commands until restart.
            await("Plugin kotlin-api-tests registered commands, keeping its library loaded")
            // Leave several ticks for any queued work to expose callbacks after unload.
            Thread.sleep(500)
        }
    }
}
