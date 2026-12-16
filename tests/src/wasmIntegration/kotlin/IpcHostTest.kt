import kotlin.test.Test

class IpcHostTest {
    @Test
    fun twoPluginsMessageEachOtherThroughTheHost() {
        // The THROWN case must log the peer's exception exactly once.
        PumpkinHost(expectedError = "Plugin callback handleIpcMessage failed: boom").run(withPeer = true) {
            command("kotlinipctest")
            val cases = listOf(
                "ECHO", "BINARY", "EMPTY", "LARGE", "REJECTED", "THROWN", "UNKNOWN_OP",
                "UNKNOWN_RECIPIENT", "SELF", "NESTED", "CLEARED", "NO_HANDLER", "DONE",
            )
            cases.forEach { await("KOTLIN_IPC:$it") }
            command("plugin unload kotlin-ipc-peer")
            await("KOTLIN_PEER:UNLOAD")
            await("Plugin kotlin-ipc-peer unloaded successfully")
            command("kotlinipcunloaded")
            await("KOTLIN_IPC:AFTER_UNLOAD")
        }
    }
}
