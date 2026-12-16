package org.pumpkinmc.plugin

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.pumpkinmc.api.runtime.ComponentException

class PluginIpcTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun ubytes(vararg values: Int) = values.map { it.toUByte() }
    private fun noManual(): Result<List<UByte>> = error("Unexpected manual dispatch")

    @Test fun sendConvertsBytesBothWays() = runBlocking<Unit> {
        var sent: Pair<String, List<UByte>>? = null
        val ipc = PluginIpc { recipient, message ->
            sent = recipient to message
            Result.success(Result.success(ubytes(7, 255)))
        }
        val reply = ipc.send("other", bytes(1, 128, 255)).getOrThrow()
        assertEquals("other" to ubytes(1, 128, 255), sent)
        assertContentEquals(bytes(7, 255), reply)
    }

    @Test fun unreachableRecipientFailsWithAnIpcException() = runBlocking<Unit> {
        val ipc = PluginIpc { _, _ -> Result.failure(ComponentException(Unit)) }
        val failure = assertIs<IpcException>(ipc.send("ghost", bytes()).exceptionOrNull())
        assertTrue("ghost" in failure.message.orEmpty())
    }

    @Test fun rejectionFromTheRecipientCarriesItsReason() = runBlocking<Unit> {
        val ipc = PluginIpc { _, _ -> Result.success(Result.failure(ComponentException("not allowed"))) }
        assertEquals("not allowed", assertIs<IpcException>(ipc.send("other", bytes()).exceptionOrNull()).message)
    }

    @Test fun incomingMessagesReachTheHandlerAndTheReplyIsEncoded() = runBlocking<Unit> {
        val ipc = PluginIpc()
        ipc.onMessage { sender, message -> (sender + message.size).encodeToByteArray() }
        val reply = ipc.dispatch("alpha", ubytes(1, 2, 3), ::noManual).getOrThrow()
        assertEquals("alpha3", reply.map { it.toByte() }.toByteArray().decodeToString())
    }

    @Test fun anIpcExceptionBecomesAStringRejection() = runBlocking<Unit> {
        val ipc = PluginIpc()
        ipc.onMessage { _, _ -> throw IpcException("busy") }
        val failure = assertIs<ComponentException>(ipc.dispatch("a", emptyList(), ::noManual).exceptionOrNull())
        assertEquals("busy", failure.value)
    }

    @Test fun otherExceptionsPropagateSoTheBridgeCanLogThem() = runBlocking<Unit> {
        val ipc = PluginIpc()
        val failure = IllegalStateException("bug")
        ipc.onMessage { _, _ -> throw failure }
        assertSame(failure, assertFailsWith<IllegalStateException> { ipc.dispatch("a", emptyList(), ::noManual) })
    }

    @Test fun theHandlerFinishesBeforeDispatchReturns() = runBlocking<Unit> {
        val ipc = PluginIpc()
        var handled = false
        ipc.onMessage { _, _ ->
            handled = true
            bytes(7)
        }
        val reply = ipc.dispatch("a", emptyList(), ::noManual).getOrThrow()
        assertTrue(handled)
        assertEquals(ubytes(7), reply)
    }

    @Test fun withoutAHandlerTheManualCallbackAnswers() = runBlocking<Unit> {
        val reply = PluginIpc().dispatch("a", emptyList()) { Result.success(ubytes(9)) }
        assertEquals(ubytes(9), reply.getOrThrow())
    }

    @Test fun clearingOrClosingStopsTheHandlerAndClosingBlocksNewOnes() = runBlocking<Unit> {
        val ipc = PluginIpc()
        ipc.onMessage { _, _ -> bytes(1) }
        ipc.clearHandler()
        assertTrue(ipc.dispatch("a", emptyList()) { Result.success(emptyList()) }.getOrThrow().isEmpty())
        ipc.onMessage { _, _ -> bytes(1) }
        ipc.close()
        assertTrue(ipc.dispatch("a", emptyList()) { Result.success(emptyList()) }.getOrThrow().isEmpty())
        assertFailsWith<IllegalStateException> { ipc.onMessage { _, _ -> bytes() } }
    }
}
