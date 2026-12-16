package org.pumpkinmc.api

// A contract double for the host's IPC import. Tests replace the send function through PluginIpc.
object Ipc {
    suspend fun sendIpcMessage(recipient: String, message: List<UByte>): Result<Result<List<UByte>>> =
        error("Tests inject their own sender.")
}
