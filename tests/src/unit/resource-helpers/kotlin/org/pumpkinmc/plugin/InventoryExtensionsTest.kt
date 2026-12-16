package org.pumpkinmc.plugin

import kotlin.test.*
import org.pumpkinmc.api.Inventory
import org.pumpkinmc.api.ItemStack
import org.pumpkinmc.api.Player

class InventoryExtensionsTest {
    private fun inventory(vararg items: Int?) = Inventory.Inventory(items.toMutableList())

    @Test fun indicesAreValidatedBeforeAcquiringOrTransferringItems() {
        val inventory = inventory(1)
        val replacement = ItemStack.ItemStack(2)
        assertFailsWith<IllegalArgumentException> { inventory[-1] }
        assertFailsWith<IllegalArgumentException> { inventory[1] }
        assertFailsWith<IllegalArgumentException> { inventory[Int.MAX_VALUE] = replacement }
        assertTrue(inventory.reads.isEmpty())
        assertTrue(replacement.owned)
    }

    @Test fun operatorsExposeOwnershipAndSupportEmptySlots() {
        val inventory = inventory(1)
        val original = inventory[0]!!
        assertTrue(original.owned)
        original.close()
        val replacement = ItemStack.ItemStack(2)
        inventory[0] = replacement
        assertFalse(replacement.owned)
        assertEquals(2, inventory.slots[0])
        inventory[0] = null
        assertNull(inventory[0])
    }

    @Test fun withItemClosesHandlesAndAllowsEmptySlots() {
        val inventory = inventory(1, null)
        assertEquals(1, inventory.withItem(0) { it!!.value })
        assertEquals(1, inventory.acquired.single().drops)
        assertNull(inventory.withItem(1) { it })
        assertTrue(inventory.owned)
    }

    @Test fun iterationSkipsEmptySlotsAndClosesEachHandle() {
        val inventory = inventory(1, null, 3)
        val visited = mutableListOf<Pair<Int, Int>>()
        inventory.forEachItem { slot, item -> visited.add(slot to item.value) }
        assertEquals(listOf(0 to 1, 2 to 3), visited)
        assertTrue(inventory.acquired.all { it.drops == 1 })
    }

    @Test fun failingIterationDoesNotAcquireLaterSlots() {
        val inventory = inventory(1, 2, 3)
        val failure = IllegalStateException("Callback failed")
        assertSame(failure, assertFailsWith<IllegalStateException> {
            inventory.forEachItem { _, _ -> throw failure }
        })
        assertEquals(listOf(0u), inventory.reads)
        assertEquals(1, inventory.acquired.single().drops)
    }

    @Test fun updateMayTransferTheCurrentItemOrClearIt() {
        val inventory = inventory(1)
        inventory.updateItem(0) { it }
        assertEquals(0, inventory.acquired.single().drops)
        assertFalse(inventory.acquired.single().owned)
        inventory.updateItem(0) { null }
        assertNull(inventory.slots[0])
        assertEquals(1, inventory.acquired.last().drops)
    }

    @Test fun replacementUpdateClosesOriginalAndTransfersReplacement() {
        val inventory = inventory(1)
        val replacement = ItemStack.ItemStack(2)
        inventory.updateItem(0) { replacement }
        assertEquals(1, inventory.acquired.single().drops)
        assertFalse(replacement.owned)
        assertEquals(0, replacement.drops)
        assertEquals(2, inventory.slots[0])
    }

    @Test fun callbackFailureClosesOriginalWithoutSettingSlot() {
        val inventory = inventory(1)
        assertFailsWith<IllegalStateException> { inventory.updateItem(0) { error("failed") } }
        assertEquals(1, inventory.acquired.single().drops)
        assertEquals(1, inventory.slots[0])
    }

    @Test fun failureBeforeTransferClosesBothHandles() {
        val inventory = inventory(1)
        inventory.setFailure = IllegalStateException("Set failed")
        val replacement = ItemStack.ItemStack(2)
        assertFailsWith<IllegalStateException> { inventory.updateItem(0) { replacement } }
        assertEquals(1, inventory.acquired.single().drops)
        assertEquals(1, replacement.drops)
    }

    @Test fun closeFailureIsSuppressedOntoCallbackFailure() {
        val inventory = inventory(1)
        val primary = IllegalArgumentException("callback")
        val secondary = IllegalStateException("close")
        inventory.itemCloseFailure = secondary
        assertSame(primary, assertFailsWith<IllegalArgumentException> {
            inventory.withItem(0) { throw primary }
        })
        assertSame(secondary, primary.suppressedExceptions.single())
    }

    @Test fun failedUpdatePreservesBothCloseErrors() {
        val inventory = inventory(1)
        val primary = IllegalStateException("set")
        val originalClose = IllegalStateException("original close")
        val replacementClose = IllegalStateException("replacement close")
        inventory.setFailure = primary
        inventory.itemCloseFailure = originalClose
        val replacement = ItemStack.ItemStack(2).also { it.closeFailure = replacementClose }
        assertSame(primary, assertFailsWith<IllegalStateException> {
            inventory.updateItem(0) { replacement }
        })
        assertEquals(listOf<Throwable>(replacementClose, originalClose), primary.suppressedExceptions)
    }

    @Test fun playerInventoryScopesCloseOnlyAcquiredHandlesEvenOnFailure() {
        val main = inventory(1)
        val playerInventory = Inventory.PlayerInventory(main)
        val player = Player.Player(playerInventory)
        assertFailsWith<IllegalStateException> {
            player.withInventory { inventory -> inventory.withMainInventory { error("callback") } }
        }
        assertEquals(1, main.drops)
        assertEquals(1, playerInventory.drops)
        assertEquals(listOf<Int?>(1), main.slots)
    }

    @Test fun hotbarSlotIsLimitedToZeroThroughEight() {
        val playerInventory = Inventory.PlayerInventory(inventory())
        playerInventory.selectedHotbarSlot = 8
        assertEquals(8, playerInventory.selectedHotbarSlot)
        playerInventory.selectedHotbarSlot = 0
        assertFailsWith<IllegalArgumentException> { playerInventory.selectedHotbarSlot = -1 }
        assertFailsWith<IllegalArgumentException> { playerInventory.selectedHotbarSlot = 9 }
        assertEquals(0, playerInventory.selectedHotbarSlot)
    }
}
