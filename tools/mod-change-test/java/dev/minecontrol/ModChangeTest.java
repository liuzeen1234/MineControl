package dev.minecontrol;

import com.google.gson.*;
import com.mojang.blaze3d.platform.InputConstants;
import dev.minecontrol.mixin.KeyboardInvoker;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.network.syncher.EntityDataAccessor;

/** File-triggered bridge for isolated live testing; never part of the main Mod. */
public final class ModChangeTest implements ClientModInitializer {
    final Path config = FabricLoader.getInstance().getConfigDir();
    CompletableFuture<JsonObject> pending;
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            try {
                if (mc.gui.screen() instanceof TitleScreen && Files.exists(config.resolve("mod-change-load.trigger"))) {
                    Files.delete(config.resolve("mod-change-load.trigger"));
                    MineControlClient.setApiInputBlocked(true);
                    mc.createWorldOpenFlows().openWorld("mod-change-test", () -> {});
                }
                if (pending != null) {
                    if (!pending.isDone()) return;
                    Files.writeString(config.resolve("mod-change.response.json"), pending.join().toString());
                    pending = null;
                }
                Path request = config.resolve("mod-change.request.json");
                if (!Files.exists(request)) return;
                JsonObject r = JsonParser.parseString(Files.readString(request)).getAsJsonObject();
                Files.delete(request);
                JsonObject result = new JsonObject(); result.add("id", r.get("id"));
                try {
                    switch (r.get("action").getAsString()) {
                        case "commands", "trade", "bite", "chest" -> {
                            var server = mc.getSingleplayerServer();
                            if (server == null) throw new IllegalStateException("No isolated integrated server");
                            UUID playerId = mc.player.getUUID();
                            pending = CompletableFuture.supplyAsync(() -> {
                                try {
                                    var player = server.getPlayerList().getPlayer(playerId);
                                    switch(r.get("action").getAsString()) {
                                        case "commands" -> {
                                            var codes = new JsonArray();
                                            for (var cmd : r.getAsJsonArray("commands")) server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), cmd.getAsString().replace("@PLAYER@", player.getName().getString()));
                                            result.add("codes", codes);
                                        }
                                        case "trade" -> {
                                            var villager = player.level().getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(12)).stream().filter(Villager::isAlive).findFirst().orElseThrow();
                                            villager.mobInteract(player, InteractionHand.MAIN_HAND);
                                        }
                                        case "chest" -> player.openMenu((net.minecraft.world.MenuProvider) player.level().getBlockEntity(new net.minecraft.core.BlockPos(2,100,-2)));
                                        case "bite" -> {
                                            FishingHook hook = player.fishing;
                                            if(hook == null) throw new IllegalStateException("No actual fishing hook");
                                            var field = FishingHook.class.getDeclaredField("DATA_BITING"); field.setAccessible(true);
                                            @SuppressWarnings("unchecked") var key = (EntityDataAccessor<Boolean>) field.get(null);
                                            hook.getEntityData().set(key, r.get("value").getAsBoolean());
                                        }
                                    }
                                    result.addProperty("ok", true);
                                } catch(Throwable e) { result.addProperty("ok", false); result.addProperty("error", e.toString()); }
                                return result;
                            }, server);
                            return;
                        }
                        case "ready" -> { mc.gui.setScreen(null); MineControlClient.setApiInputBlocked(false); }
                        case "f9" -> ((KeyboardInvoker) mc.keyboardHandler).minecontrol$key(mc.getWindow().handle(), InputConstants.PRESS, new KeyEvent(InputConstants.KEY_F9,0,0));
                        case "resume" -> MineControlClient.javaMacros().resume();
                        case "prepare" -> result.addProperty("token", controller().coordinator().prepare("NeverStarted.jar"));
                        case "start" -> {
                            MineControlClient.javaMacros().resume();
                            MineControlClient.javaMacros().refresh().join();
                            result.addProperty("started", MineControlClient.javaMacros().start(r.get("file").getAsString()));
                        }
                        case "inspect" -> {
                            result.addProperty("captured", MineControlClient.inputCaptured());
                            result.addProperty("sessions", controller().coordinator().active());
                            result.addProperty("processes", MineControlClient.javaMacros().active());
                            result.addProperty("manual_forward", mc.options.keyUp.isDown());
                            var runsField = JavaMacroManager.class.getDeclaredField("runs"); runsField.setAccessible(true);
                            var runs = (Map<?,?>) runsField.get(MineControlClient.javaMacros());
                            var pids = new JsonArray();
                            for(var run : runs.values()) {
                                var f = run.getClass().getDeclaredField("process"); f.setAccessible(true);
                                var p = (Process) f.get(run); if(p != null && p.isAlive()) pids.add(p.pid());
                            }
                            result.add("pids", pids);
                        }
                        case "disconnect" -> mc.disconnect(new TitleScreen(), false);
                        case "quit" -> mc.stop();
                        default -> throw new IllegalArgumentException("Unknown test action");
                    }
                    result.addProperty("ok", true);
                } catch(Throwable e) { result.addProperty("ok", false); result.addProperty("error", e.toString()); }
                Files.writeString(config.resolve("mod-change.response.json"), result.toString());
            } catch(Throwable e) { MineControlClient.LOG.error("Isolated mod change probe",e); }
        });
    }
    static Controller controller() throws Exception {
        var f = MineControlClient.class.getDeclaredField("controller"); f.setAccessible(true); return (Controller) f.get(null);
    }
}
