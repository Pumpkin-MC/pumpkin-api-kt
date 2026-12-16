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
 * A handler may suspend while sending another message, including a reply to the original sender.
 */
class PluginIpc internal constructor(
    private val sendMessage: suspend (String, List<UByte>) -> Result<Result<List<UByte>>> =
        { recipient, message -> Ipc.sendIpcMessage(recipient, message) },
) {
    private var handler: (suspend (sender: String, message: ByteArray) -> ByteArray)? = null
    private var closed = false

    /**
     * Answers messages other plugins send to this one.
     *
     * Return the reply bytes, which may be empty. Throw [IpcException] to reject a message.
     * The sender receives the exception message as the error. Other exceptions are logged,
     * and the sender receives a generic failure. Calling this again replaces the previous handler.
     *
     * Without a handler, incoming messages are rejected.
     *
     * @param handler callback producing the reply for a message
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun onMessage(handler: suspend (sender: String, message: ByteArray) -> ByteArray) {
        check(!closed) { "Cannot register an IPC handler after the plugin has unloaded" }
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
     * @return reply bytes, or an [IpcException] if delivery fails or the recipient rejects the message
     */
    suspend fun send(recipient: String, message: ByteArray): Result<ByteArray> {
        val delivery = sendMessage(recipient, message.toUByteList())
        val reply = delivery.getOrElse {
            return Result.failure(IpcException("Could not send a message to plugin '$recipient'"))
        }
        return reply.fold(
            onSuccess = { Result.success(it.toByteArray()) },
            onFailure = { Result.failure(IpcException((it as? ComponentException)?.value?.toString() ?: "The message was rejected")) },
        )
    }

    /**
     * Routes an incoming message to the handler, or to [manual] when none is registered.
     *
     * [IpcException] returns its message to the sender. Other exceptions propagate to the export bridge,
     * which logs them and returns a generic failure.
     */
    internal suspend fun dispatch(
        sender: String,
        message: List<UByte>,
        manual: () -> Result<List<UByte>>,
    ): Result<List<UByte>> {
        val current = handler ?: return manual()
        return try {
            Result.success(current(sender, message.toByteArray()).toUByteList())
        } catch (rejection: IpcException) {
            Result.failure(ComponentException(rejection.message ?: "The message was rejected"))
        }
    }

    /** Removes the handler and prevents new registrations. */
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
