package org.pumpkinmc.plugin

import org.pumpkinmc.api.Ipc
import org.pumpkinmc.api.runtime.ComponentException

/**
 * Sends messages to other plugins and answers messages sent to this one.
 *
 * Messages are plain bytes. Agree on a format with the other plugin, such as UTF-8 text or your
 * own serialization. Delivery is one-to-one and the sender waits for the reply.
 *
 * ```kotlin
 * ipc.onMessage { sender, message ->
 *     "hello $sender".encodeToByteArray()
 * }
 * val reply = ipc.send("other-plugin", "ping".encodeToByteArray()).getOrNull()
 * ```
 *
 * The handler is `suspend` so it carries over to the async v0.2 ABI. Under v0.1 it must finish
 * without suspending.
 */
class PluginIpc internal constructor(
    private val sendMessage: (String, List<UByte>) -> Result<Result<List<UByte>>> =
        { recipient, message -> Ipc.sendIpcMessage(recipient, message) },
) {
    private var handler: (suspend (sender: String, message: ByteArray) -> ByteArray)? = null
    private var closed = false

    /**
     * Answers messages other plugins send to this one.
     *
     * Return the reply bytes, which may be empty. Throw [IpcException] to reject a message; its text
     * reaches the sender as the error. Any other exception is logged and the sender receives a
     * generic failure. Calling this again replaces the previous handler.
     *
     * Without a handler, incoming messages are rejected.
     *
     * @param handler callback producing the reply for a message
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun onMessage(handler: suspend (sender: String, message: ByteArray) -> ByteArray) {
        check(!closed) { "Cannot register an IPC handler after plugin unload." }
        this.handler = handler
    }

    /** Stops answering messages. Later messages are rejected. */
    fun clearHandler() {
        handler = null
    }

    /**
     * Sends [message] to the plugin named [recipient] and waits for its reply.
     *
     * @param recipient the other plugin's name
     * @param message bytes to deliver
     * @return the reply bytes, or a failure carrying an [IpcException]. The failure covers an
     *   unknown recipient, a recipient that has no handler, and a recipient that rejects the message.
     */
    fun send(recipient: String, message: ByteArray): Result<ByteArray> {
        val delivery = sendMessage(recipient, message.toUByteList())
        val reply = delivery.getOrElse {
            return Result.failure(IpcException("Plugin '$recipient' could not be reached."))
        }
        return reply.fold(
            onSuccess = { Result.success(it.toByteArray()) },
            onFailure = { Result.failure(IpcException((it as? ComponentException)?.value?.toString() ?: "Message rejected.")) },
        )
    }

    /**
     * Routes an incoming message to the handler, or to [manual] when none is registered.
     *
     * [IpcException] becomes a clean rejection. Other exceptions propagate to the export bridge,
     * which logs them and returns a generic failure.
     */
    internal fun dispatch(
        sender: String,
        message: List<UByte>,
        manual: () -> Result<List<UByte>>,
    ): Result<List<UByte>> {
        val current = handler ?: return manual()
        return try {
            Result.success(runCallback { current(sender, message.toByteArray()) }.toUByteList())
        } catch (rejection: IpcException) {
            Result.failure(ComponentException(rejection.message ?: "Message rejected."))
        }
    }

    /** Drops the handler and prevents a new one. */
    internal fun close() {
        closed = true
        handler = null
    }
}

/**
 * Signals a failed or rejected IPC exchange.
 *
 * Throw it from [PluginIpc.onMessage] to reject a message with [message] as the reason. It is also the
 * failure type returned by [PluginIpc.send].
 */
class IpcException(message: String) : Exception(message)

private fun ByteArray.toUByteList(): List<UByte> = List(size) { this[it].toUByte() }

private fun List<UByte>.toByteArray(): ByteArray = ByteArray(size) { this[it].toByte() }
