import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.io.path.*
import kotlin.test.assertEquals

internal class PumpkinHost(private val expectedError: String? = null) {
    private val directory = Path.of(System.getProperty("pumpkin.integrationDirectory"), UUID.randomUUID().toString())
    private val log = directory.resolve("server.log")
    private val ansi = Regex("\u001B\\[[0-9;]*m")
    private val errorLevel = Regex("\\bERROR\\b")
    private lateinit var process: Process
    private lateinit var console: java.io.BufferedWriter

    fun run(withPeer: Boolean = false, test: PumpkinHost.() -> Unit) {
        val plugins = directory.resolve("plugins").createDirectories()
        Path.of(System.getProperty("pumpkin.component")).copyTo(plugins.resolve("kotlin-api-tests.wasm"))
        if (withPeer) {
            Path.of(System.getProperty("pumpkin.peerComponent")).copyTo(plugins.resolve("kotlin-ipc-peer.wasm"))
        }
        directory.resolve("pumpkin.toml").writeText("""
            seed = "1"
            [networking.java]
            enabled = true
            address = "127.0.0.1:0"
            online_mode = false
            encryption = false
            view_distance = 2
            simulation_distance = 2
            [networking.bedrock]
            enabled = false
            [networking.lan_broadcast]
            enabled = false
            [telemetry]
            enabled = false
            [plugins]
            hot_reload = false
            ask_permission_confirmation = false
            allow_unsigned = true
            verify_signatures = false
        """.trimIndent())
        process = ProcessBuilder(System.getProperty("pumpkin.serverExecutable"))
            .apply { environment()["RUST_LOG"] = "info" }
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start()
        console = process.outputStream.bufferedWriter()
        try {
            // A debug host compiles each component on load.
            val loadTimeout = System.getenv("PUMPKIN_LOAD_TIMEOUT_SECONDS")?.toLongOrNull() ?: 900L
            await("KOTLIN_TEST:LOADED", loadTimeout)
            if (withPeer) await("KOTLIN_PEER:LOADED", loadTimeout)
            test()
            command("stop")
            check(process.waitFor(30, TimeUnit.SECONDS)) { "Pumpkin did not stop.\n${diagnostics()}" }
            assertEquals(0, process.exitValue(), diagnostics())
            val text = checkedOutput()
            if (expectedError != null) {
                assertEquals(1, text.lineSequence().count { expectedError in it }, diagnostics())
            }
        } finally {
            if (process.isAlive) {
                try {
                    command("stop")
                } catch (_: IOException) {
                    // Pumpkin may have closed stdin before exiting.
                }
                if (!process.waitFor(10, TimeUnit.SECONDS)) {
                    process.descendants().forEach { it.destroyForcibly() }
                    process.destroyForcibly()
                    process.waitFor(10, TimeUnit.SECONDS)
                }
            }
            try {
                console.close()
            } catch (_: IOException) {
                // Closing a broken pipe must not mask the test failure.
            }
        }
    }

    fun command(value: String) {
        console.appendLine(value)
        console.flush()
    }

    fun await(marker: String, timeoutSeconds: Long = 120) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        while (System.nanoTime() < deadline) {
            if (marker in checkedOutput()) return
            check(process.isAlive) { "Pumpkin exited before $marker.\n${diagnostics()}" }
            Thread.sleep(50)
        }
        error("Timed out waiting for $marker.\n${diagnostics()}")
    }

    private fun output() = if (log.exists()) log.readText().replace(ansi, "") else ""

    private fun diagnostics() = "Server log: $log\n${output().takeLast(16000)}"

    private fun checkedOutput(): String {
        val text = output()
        check("KOTLIN_TEST:FAIL" !in text && text.lineSequence().none { line ->
            errorLevel.containsMatchIn(line) && (expectedError == null || expectedError !in line)
        }) { diagnostics() }
        return text
    }
}
