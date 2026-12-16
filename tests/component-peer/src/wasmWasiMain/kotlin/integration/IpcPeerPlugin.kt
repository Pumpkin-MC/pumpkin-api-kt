package integration

import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Logging
import org.pumpkinmc.plugin.IpcException
import org.pumpkinmc.plugin.PluginMetadata
import org.pumpkinmc.plugin.PumpkinPlugin

/**
 * The second plugin in the IPC host test. It answers messages from `kotlin-api-tests`.
 *
 * The first byte of every message is an opcode, so binary payloads never need parsing:
 * `E` echoes with the sender, `R` reverses the payload, `J` rejects, `X` throws, `N` relays a
 * message back to the sender (a nested A to B to A exchange) and `C` clears this plugin's handler.
 */
class IpcPeerPlugin : PumpkinPlugin() {
    override fun metadata() = PluginMetadata(
        name = "kotlin-ipc-peer",
        version = "0.1.0",
        authors = listOf("Pumpkin"),
        description = "Peer plugin for the Kotlin IPC host test",
        dependencies = emptyList(),
        permissions = emptyList(),
    )

    private fun mark(value: String) = Logging.log(Logging.Level.INFO, "KOTLIN_PEER:$value")

    override fun onLoad(context: Context.Context): Result<Unit> {
        ipc.onMessage { sender, message ->
            if (message.isEmpty()) throw IpcException("empty message")
            val payload = message.copyOfRange(1, message.size)
            when (message[0].toInt().toChar()) {
                'E' -> "echo:$sender:".encodeToByteArray() + payload
                'R' -> payload.reversedArray()
                'J' -> throw IpcException("nope")
                'X' -> throw IllegalStateException("boom")
                'N' -> "relayed:".encodeToByteArray() + ipc.send(sender, "inner".encodeToByteArray()).getOrThrow()
                'C' -> {
                    ipc.clearHandler()
                    "cleared".encodeToByteArray()
                }
                else -> throw IpcException("unknown op")
            }
        }
        mark("LOADED")
        return Result.success(Unit)
    }

    override fun onUnload(context: Context.Context): Result<Unit> {
        mark("UNLOAD")
        return Result.success(Unit)
    }
}
