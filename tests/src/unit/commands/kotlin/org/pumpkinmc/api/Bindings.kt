package org.pumpkinmc.api

/** These doubles provide the generated binding types used to test the production command helper without a host. */
open class Resource : AutoCloseable {
    var owned = true
    var drops = 0
    var closeFailure: Throwable? = null
    override fun close() {
        if (owned) drops++
        owned = false
        closeFailure?.let { throw it }
    }
    fun transfer() { owned = false }
}

interface Command {
    sealed interface CommandError {
        object InvalidRequirement : CommandError
        object PermissionDenied : CommandError
        class CommandFailed(val value: Text.TextComponent) : CommandError
    }
    sealed interface ArgumentType {
        object Bool : ArgumentType
    }
    class Command(names: List<String>, description: String) : Resource() {
        fun then(node: CommandNode) = node.transfer()
        fun executeWithHandlerId(id: UInt) = Unit
    }
    class CommandNode : Resource() {
        fun then(node: CommandNode) = node.transfer()
        fun executeWithHandlerId(id: UInt) = Unit
        fun suggestWithHandlerId(id: UInt) = Unit
        companion object {
            fun literal(name: String) = CommandNode()
            fun argument(name: String, type: ArgumentType) = CommandNode()
        }
    }
    class CommandSender : Resource()
    class ConsumedArgs : Resource()
    class SuggestionRequest(var input: String, var cursor: UInt, var start: UInt, var remaining: String)
    class CommandSuggestion(var value: String, var tooltip: Text.TextComponent?)
    class CommandSuggestions(var start: UInt, var length: UInt, var values: List<CommandSuggestion>)
}

interface Context {
    class Context : Resource() {
        fun registerCommand(command: Command.Command, permission: String) = command.transfer()
    }
}

interface Server {
    class Server : Resource()
}

interface Text {
    class TextComponent(val text: String) : Resource() {
        companion object { fun text(plain: String) = TextComponent(plain) }
    }
}
