package org.pumpkinmc.api

// These test bindings track handle transfers and repeated closes without the Wasm ABI.
open class Resource : AutoCloseable {
    var owned = true
    var drops = 0
    var closeFailure: Throwable? = null
    override fun close() {
        if (owned) {
            drops++
            closeFailure?.let { throw it }
            owned = false
        }
    }
}
object ItemStack { class ItemStack(val value: Int) : Resource() }
object Inventory {
    class Inventory(val slots: MutableList<Int?>) : Resource() {
        val acquired = mutableListOf<ItemStack.ItemStack>()
        val reads = mutableListOf<UInt>()
        var setFailure: Throwable? = null
        var itemCloseFailure: Throwable? = null
        fun getSize(): UInt = slots.size.toUInt()
        fun getItem(slot: UInt): ItemStack.ItemStack? {
            reads.add(slot)
            return slots[slot.toInt()]?.let {
                ItemStack.ItemStack(it).also { item ->
                    item.closeFailure = itemCloseFailure
                    acquired.add(item)
                }
            }
        }
        fun setItem(slot: UInt, item: ItemStack.ItemStack?) {
            setFailure?.let { throw it }
            slots[slot.toInt()] = item?.value
            item?.owned = false
        }
    }
    class PlayerInventory(val main: Inventory) : Resource() {
        var selected: UByte = 0u
        fun asInventory(): Inventory = main
        fun getSelectedSlot(): UByte = selected
        fun setSelectedSlot(slot: UByte) { selected = slot }
    }
}
object Player {
    class Player(private val inventory: Inventory.PlayerInventory) {
        fun getInventory(): Inventory.PlayerInventory = inventory
    }
}
