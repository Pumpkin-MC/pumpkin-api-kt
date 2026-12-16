package org.pumpkinmc.plugin

import org.pumpkinmc.api.Inventory
import org.pumpkinmc.api.ItemStack
import org.pumpkinmc.api.Player

/**
 * Returns the item in [slot], or `null` when the slot is empty.
 *
 * The returned handle belongs to you. Use `use` to close it after reading, or
 * transfer it to a WIT operation that consumes it. Closing the handle does not
 * remove the item from the inventory.
 *
 * @param slot zero-based inventory slot
 * @return an owned item handle, or `null`
 * @throws IllegalArgumentException if [slot] is outside the inventory
 */
operator fun Inventory.Inventory.get(slot: Int): ItemStack.ItemStack? {
    checkSlot(slot)
    return getItem(slot.toUInt())
}

/**
 * Sets [slot] to [item], or clears the slot when [item] is `null`.
 *
 * A successful call transfers the item handle to Pumpkin. Do not reuse that
 * handle afterward. If slot validation fails, ownership stays with you.
 *
 * @param slot zero-based inventory slot
 * @param item owned item handle to transfer, or `null` to clear the slot
 * @throws IllegalArgumentException if [slot] is outside the inventory
 */
operator fun Inventory.Inventory.set(slot: Int, item: ItemStack.ItemStack?) {
    checkSlot(slot)
    setItem(slot.toUInt(), item)
}

/**
 * Reads an item for [action] and closes its handle when the action finishes.
 *
 * The action receives `null` for an empty slot. Return the value you need from the item.
 * Do not return the item handle because it closes when the action finishes.
 *
 * @param slot zero-based inventory slot
 * @param action operation on the item, if present
 * @return the value returned by [action]
 * @throws IllegalArgumentException if [slot] is outside the inventory
 */
fun <R> Inventory.Inventory.withItem(slot: Int, action: (ItemStack.ItemStack?) -> R): R =
    this[slot].use(action)

/**
 * Visits occupied slots in order and closes each item handle after [action].
 *
 * Each item handle closes before the next slot is read. If the action throws,
 * iteration stops. Do not keep the item handles after the action returns.
 *
 * @param action operation receiving the slot index and its item
 * @throws IllegalStateException if the inventory size cannot fit in an [Int]
 */
fun Inventory.Inventory.forEachItem(action: (slot: Int, item: ItemStack.ItemStack) -> Unit) {
    val size = getSize()
    check(size <= Int.MAX_VALUE.toUInt()) { "The inventory is too large to index with an Int" }
    for (slot in 0 until size.toInt()) {
        withItem(slot) { item -> if (item != null) action(slot, item) }
    }
}

/**
 * Reads an item, applies [update] and writes the result back to [slot].
 *
 * Return the current item, a newly owned item, or `null` to clear the slot. The
 * result transfers to Pumpkin. Neither handle may be kept after this call. Handles
 * acquired for the update are also released if it fails.
 *
 * If [update] throws, the helper does not call the slot setter. Changes already
 * made through an item handle are not rolled back. Reading and setting are
 * separate host calls, so this operation is not atomic.
 *
 * @param slot zero-based inventory slot
 * @param update operation producing the replacement item, or `null`
 * @throws IllegalArgumentException if [slot] is outside the inventory
 */
fun Inventory.Inventory.updateItem(slot: Int, update: (ItemStack.ItemStack?) -> ItemStack.ItemStack?) {
    withItem(slot) { current ->
        val replacement = update(current)
        if (replacement === current) {
            this[slot] = current
        } else {
            replacement.use { this[slot] = it }
        }
    }
}

/**
 * Opens this player's inventory for [action] and closes the acquired handle.
 *
 * The player handle stays open. Return the value you need from the inventory,
 * without keeping its handle.
 *
 * @param action operation on the player's inventory
 * @return the value returned by [action]
 */
fun <R> Player.Player.withInventory(action: (Inventory.PlayerInventory) -> R): R =
    getInventory().use(action)

/**
 * Opens the player's main inventory for [action], including hotbar and storage.
 *
 * The main-inventory handle closes when [action] finishes. The player-inventory
 * handle stays open. Do not keep the main-inventory handle after the action returns.
 *
 * @param action operation on the 36 main inventory slots
 * @return the value returned by [action]
 */
fun <R> Inventory.PlayerInventory.withMainInventory(action: (Inventory.Inventory) -> R): R =
    asInventory().use(action)

/**
 * Selects a hotbar slot from `0` through `8`.
 *
 * @throws IllegalArgumentException if a value outside that range is assigned
 */
var Inventory.PlayerInventory.selectedHotbarSlot: Int
    get() = getSelectedSlot().toInt()
    set(value) {
        require(value in 0..8) { "Hotbar slot must be between 0 and 8, got $value" }
        setSelectedSlot(value.toUByte())
    }

private fun Inventory.Inventory.checkSlot(slot: Int) {
    require(slot >= 0 && slot.toUInt() < getSize()) { "Inventory slot $slot is out of bounds" }
}
