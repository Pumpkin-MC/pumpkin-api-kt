package org.pumpkinmc.plugin

/** Stores callbacks under IDs that Pumpkin can pass back to this plugin. */
internal class HandlerRegistry<T> {
    private val handlers = mutableMapOf<UInt, T>()
    // Kotlin helpers use the upper half of the ID space. Manual handlers must use the lower half.
    private val firstId = 0x8000_0000u
    private var nextId = firstId

    /** Checks whether this ID was allocated, including IDs whose callbacks were removed. */
    fun wasAllocated(id: UInt): Boolean =
        id in firstId..<nextId

    /** Assigns a new ID. Removed IDs are never reused. */
    fun add(handler: T): UInt {
        check(nextId != UInt.MAX_VALUE) {
            "No callback IDs are left"
        }
        val id = nextId++
        handlers[id] = handler
        return id
    }

    operator fun get(id: UInt): T? = handlers[id]

    fun remove(id: UInt): T? = handlers.remove(id)

    /** Releases callbacks without resetting IDs or forgetting which ones were allocated. */
    fun clear() = handlers.clear()
}
