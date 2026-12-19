package dev.minecontrol;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.ContainerInput;

final class InventoryHotbar {
    private InventoryHotbar() {}

    static void swap(Minecraft client, int slot, int hotbar, String item) {
        var player = client.player;
        if (slot < 9 || slot >= 36 || hotbar < 0 || hotbar >= 9)
            throw new IllegalArgumentException("Expected a main inventory slot (9..35) and a hotbar slot (0..8)");
        if (client.gui.screen() != null || player == null || client.gameMode == null
                || player.containerMenu != player.inventoryMenu || client.gameMode.isSpectator())
            throw new IllegalArgumentException("Player inventory must be available with no screen open");
        var inventory = player.getInventory();
        var stack = inventory.getItem(slot);
        if (stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(item)
                || !player.inventoryMenu.getCarried().isEmpty())
            throw new IllegalArgumentException("Inventory changed or an item is held on the cursor");
        var menu = player.inventoryMenu;
        for (var source : menu.slots) {
            if (source.container == inventory && source.getContainerSlot() == slot) {
                client.gameMode.handleContainerInput(menu.containerId, source.index, hotbar, ContainerInput.SWAP, player);
                return;
            }
        }
        throw new IllegalArgumentException("Player inventory slot could not be resolved");
    }
}
