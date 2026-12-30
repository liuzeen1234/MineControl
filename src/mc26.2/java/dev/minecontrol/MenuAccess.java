package dev.minecontrol;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/** Reads the actual open client menu, including server-provided names and lore. */
public final class MenuAccess {
    private MenuAccess() {}

    private static AbstractContainerScreen<?> require(Minecraft client, Screen screen) {
        if (client.player == null || client.level == null || !(screen instanceof AbstractContainerScreen<?> container)
                || container.getMenu() != client.player.containerMenu)
            throw new IllegalStateException("No active container screen");
        return container;
    }

    public static JsonObject snapshot(Minecraft client, Screen screen, long tick) {
        var container = require(client, screen);
        var menu = container.getMenu();
        var result = new JsonObject();
        result.addProperty("tick", tick);
        result.addProperty("source", "client_snapshot");
        result.addProperty("title", screen.getTitle().getString());
        result.addProperty("container_id", menu.containerId);
        result.addProperty("state_id", menu.getStateId());
        result.addProperty("cursor_empty", menu.getCarried().isEmpty());
        var slots = new JsonArray();
        for (var slot : menu.slots) {
            // Player inventory is unrelated to server menu documentation, and may be very large.
            if (slot.container == client.player.getInventory()) continue;
            var entry = new JsonObject();
            var stack = slot.getItem();
            entry.addProperty("slot", slot.index);
            entry.addProperty("x", slot.x); entry.addProperty("y", slot.y);
            entry.addProperty("id", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            entry.addProperty("count", stack.getCount());
            entry.addProperty("name", stack.isEmpty() ? "" : stack.getHoverName().getString());
            var lore = new JsonArray();
            var lines = stack.get(DataComponents.LORE);
            if (lines != null) for (var line : lines.lines()) lore.add(line.getString());
            entry.add("lore", lore);
            // The encoded stack preserves custom data and structured text, without default components.
            entry.add("stack", stack.isEmpty() ? new JsonObject() : ItemStack.CODEC.encodeStart(
                    client.level.registryAccess().createSerializationContext(JsonOps.INSTANCE), stack).getOrThrow());
            slots.add(entry);
        }
        result.add("slots", slots);
        if (menu instanceof net.minecraft.world.inventory.MerchantMenu merchant) {
            var offers = new JsonArray();
            for (var offer : merchant.getOffers()) {
                var entry = new JsonObject();
                entry.add("result", describe(client, offer.getResult()));
                entry.add("cost_a", describe(client, offer.getCostA()));
                entry.add("cost_b", offer.getCostB().isEmpty()?new JsonObject():describe(client, offer.getCostB()));
                entry.addProperty("out_of_stock", offer.isOutOfStock());
                entry.addProperty("uses", offer.getUses());
                offers.add(entry);
            }
            result.add("offers", offers);
            result.addProperty("merchant_xp", merchant.getTraderXp());
        }
        return ObservationData.bounded(result);
    }

    private static JsonObject describe(Minecraft client, ItemStack stack) {
        var entry = new JsonObject();
        entry.addProperty("id", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        entry.addProperty("count", stack.getCount());
        entry.addProperty("name", stack.getHoverName().getString());
        var lore = new JsonArray();
        var lines = stack.get(DataComponents.LORE);
        if (lines != null) for (var line : lines.lines()) lore.add(line.getString());
        entry.add("lore", lore);
        entry.add("stack", ItemStack.CODEC.encodeStart(client.level.registryAccess().createSerializationContext(JsonOps.INSTANCE), stack).getOrThrow());
        return entry;
    }

    public static void lockTrade(Minecraft client, Screen screen, int containerId, int stateId,
                                 int offerIndex, int uses, boolean take) {
        var menu=require(client,screen).getMenu();
        if(!(menu instanceof net.minecraft.world.inventory.MerchantMenu merchant)||menu.containerId!=containerId
                ||menu.getStateId()!=stateId||!menu.getCarried().isEmpty())throw new IllegalStateException("Stale merchant menu or occupied cursor");
        if(offerIndex<0||offerIndex>=merchant.getOffers().size())throw new IllegalArgumentException("Invalid offer");
        var offer=merchant.getOffers().get(offerIndex);
        var cost=offer.getCostA();var output=offer.getResult();
        boolean bookshelf=cost.is(net.minecraft.world.item.Items.EMERALD)&&output.is(net.minecraft.world.item.Items.BOOKSHELF)&&output.getCount()==1;
        boolean paper=cost.is(net.minecraft.world.item.Items.PAPER)&&output.is(net.minecraft.world.item.Items.EMERALD)&&output.getCount()==1;
        if((!bookshelf&&!paper)||!offer.getCostB().isEmpty()||offer.isOutOfStock()||offer.getUses()!=uses)
            throw new IllegalStateException("Unsupported, exhausted or changed locking trade");
        var destination=menu.slots.stream().filter(slot->slot.container==client.player.getInventory()
                &&slot.getContainerSlot()>=0&&slot.getContainerSlot()<36&&slot.getItem().isEmpty()).findFirst()
                .orElseThrow(()->new IllegalStateException("One empty inventory slot required"));
        if(!take) {
            int count=0;for(var slot:menu.slots)if(slot.container==client.player.getInventory()&&slot.getContainerSlot()<36&&slot.getContainerSlot()>=0
                    &&net.minecraft.world.item.ItemStack.isSameItemSameComponents(slot.getItem(),cost))count+=slot.getItem().getCount();
            if(count<cost.getCount())throw new IllegalStateException("Insufficient payment items");
            merchant.setSelectionHint(offerIndex);merchant.tryMoveItems(offerIndex);
            client.getConnection().send(new net.minecraft.network.protocol.game.ServerboundSelectTradePacket(offerIndex));
        } else {
            if(!offer.satisfiedBy(menu.getSlot(0).getItem(),menu.getSlot(1).getItem())
                    ||!ItemStack.matches(menu.getSlot(2).getItem(),output))throw new IllegalStateException("Trade result not ready");
            // Normal pickup executes exactly once; quick-move could execute multiple trades.
            client.gameMode.handleContainerInput(menu.containerId,2,0,ContainerInput.PICKUP,client.player);
            if(!ItemStack.matches(menu.getCarried(),output))throw new IllegalStateException("Unexpected trade cursor; stopped");
            client.gameMode.handleContainerInput(menu.containerId,destination.index,0,ContainerInput.PICKUP,client.player);
        }
    }

    public static void click(Minecraft client, Screen screen, int containerId, int stateId,
                             String title, int index, String expectedName) {
        var container = require(client, screen);
        var menu = container.getMenu();
        if (menu.containerId != containerId || menu.getStateId() != stateId
                || !screen.getTitle().getString().equals(title))
            throw new IllegalArgumentException("Stale menu; read a new snapshot");
        if (index < 0 || index >= menu.slots.size()) throw new IllegalArgumentException("Invalid menu slot");
        var slot = menu.slots.get(index);
        if (slot.container == client.player.getInventory() || slot.getItem().isEmpty()
                || !slot.getItem().getHoverName().getString().equals(expectedName))
            throw new IllegalArgumentException("Menu slot changed or belongs to player inventory");
        if (!menu.getCarried().isEmpty()) throw new IllegalStateException("Cursor must be empty");
        client.gameMode.handleContainerInput(menu.containerId, index, 0, ContainerInput.PICKUP, client.player);
    }
}
