package org.pumpkinmc.api

// Records log output so tests can assert on what a plugin reports.
interface Logging {
    enum class Level { TRACE, DEBUG, INFO, WARN, ERROR }

    fun log(level: Level, message: String)

    companion object Import : Logging {
        val messages = mutableListOf<String>()
        var failure: Throwable? = null

        override fun log(level: Level, message: String) {
            failure?.let { throw it }
            messages += "$level: $message"
        }
    }
}
