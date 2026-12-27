package dev.minecontrol;

import com.google.gson.GsonBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.EntityHitResult;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Explicit opt-in, isolated-world regression using a real server-opened villager menu. */
public final class MerchantCursorClientTest implements ClientModInitializer {
    private final Path config = FabricLoader.getInstance().getConfigDir();
    private final List<String> checks = new ArrayList<>();
    private final List<Object> samples = new ArrayList<>();
    private CompletableFuture<?> pending;
    private int stage, ticks, stoppedTicks;
    private float[] firstOpenBefore;
    private boolean ready;
    private static final String PROGRAM = "MerchantCursorProbe.java";

    @Override public void onInitializeClient() {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (stage != -2) return;
            try {
                float[] atExit = pointer();
                samples.add(Map.of("phase", "client stopping before window destruction", "pointer", atExit));
                check(Arrays.equals(firstOpenBefore, atExit), "desktop pointer unchanged through client shutdown");
                report("passed", "");
            } catch (Throwable error) { report("failed", error.toString()); }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try { tick(client); }
            catch (Throwable error) {
                MineControlClient.LOG.error("Merchant cursor regression failed", error);
                MineControlClient.stopRunningMacros();
                MineControlClient.setApiInputBlocked(false);
                report("failed", error.toString()); stage = -1;
            }
        });
    }
    private void tick(Minecraft client) throws Exception {
        if (stage < 0) return;
        if (stage == 0) {
            if (!(client.gui.screen() instanceof TitleScreen) || !Files.exists(config.resolve("merchant-cursor-test.trigger"))) return;
            Files.delete(config.resolve("merchant-cursor-test.trigger"));
            samples.add(Map.of("phase", "before world load", "pointer", pointer(), "windowCenter", windowCenter(client)));
            // Protect the user's pointer during world loading too, before any vanilla grab.
            MineControlClient.setApiInputBlocked(true);
            client.createWorldOpenFlows().openWorld("cursor-test", () -> {});
            stage = 1; return;
        }
        if (++ticks > 2400) throw new AssertionError("timeout at stage " + stage);
        if (pending != null) {
            if (!pending.isDone()) return;
            pending.join(); pending = null;
        }
        if (stage == 1) {
            if (client.player == null || client.level == null || client.getSingleplayerServer() == null) return;
            client.gui.setScreen(null);
            var server = client.getSingleplayerServer();
            String name = client.player.getName().getString();
            pending = CompletableFuture.runAsync(() -> {
                var source = server.createCommandSourceStack();
                server.getCommands().performPrefixedCommand(source, "gamemode creative " + name);
                server.getCommands().performPrefixedCommand(source, "execute at " + name + " run summon villager ~1 ~ ~ {UUID:[I;1,2,3,4],NoAI:1b,Invulnerable:1b,Tags:[\"cursor_probe\"],VillagerData:{profession:\"minecraft:librarian\",level:2,type:\"minecraft:plains\"}}");
            }, server);
            stage = 2; return;
        }
        if (stage == 2) {
            MineControlClient.javaMacros().resume();
            Path source = config.resolve(PROGRAM);
            Files.writeString(source, "class MerchantCursorProbe { public static void main(String[] args) throws Exception { try (var mc = dev.minecontrol.sdk.MineControl.connect(Integer.parseInt(args[0]), dev.minecontrol.sdk.MineControl.MacroRole.EXECUTION, \"MerchantCursorProbe\")) { while (!mc.stopRequested()) Thread.sleep(50); } } }");
            pending = MineControlClient.javaMacros().addFiles(List.of(source));
            stage = 3; return;
        }
        if (stage == 3) {
            check(MineControlClient.javaMacros().start(PROGRAM), "real Java execution macro started");
            stage = 4; return;
        }
        if (stage == 4) {
            if (!MineControlClient.javaMacros().executing()) return;
            MineControlClient.setApiInputBlocked(false);
            MineControlClient.updateInputCapture();
            if (!ready) {
                samples.add(Map.of("phase", "ready before first merchant interaction", "pointer", pointer(),
                        "windowCenter", windowCenter(client), "windowFocused", focused(client)));
                report("ready", ""); ready = true;
            }
            if (!Files.exists(config.resolve("merchant-cursor-test.measure"))) return;
            Files.delete(config.resolve("merchant-cursor-test.measure"));
            var villagers = client.level.getEntitiesOfClass(Villager.class, client.player.getBoundingBox().inflate(4), v -> v.getUUID().equals(new UUID(4294967298L, 12884901892L)));
            if (villagers.isEmpty()) return;
            var villager = villagers.getFirst();
            firstOpenBefore = pointer();
            float[] center = windowCenter(client);
            check(Math.hypot(firstOpenBefore[0] - center[0], firstOpenBefore[1] - center[1]) > 80,
                    "system pointer starts more than 80 desktop pixels away from game window center");
            samples.add(Map.of("phase", "immediately before first merchant interaction", "pointer", firstOpenBefore,
                    "windowCenter", center, "windowFocused", focused(client)));
            client.gameMode.interact(client.player, villager, new EntityHitResult(villager), InteractionHand.MAIN_HAND);
            stage = 5; return;
        }
        if (stage == 5) {
            if (!(client.gui.screen() instanceof MerchantScreen merchant)) return;
            float[] firstOpenAfter = pointer();
            samples.add(Map.of("phase", "first real merchant screen opened", "before", firstOpenBefore,
                    "after", firstOpenAfter, "windowFocused", focused(client)));
            check(Arrays.equals(firstOpenBefore, firstOpenAfter), "first server-opened merchant screen preserves global desktop pointer");
            check(!merchant.getMenu().getOffers().isEmpty(), "real villager trade offers received from integrated server");
            check(MineControlClient.inputCaptured(), "macro input capture active for merchant test");
            // Warm up native coordinate queries before the measured transitions.
            pointer();
            SDLMouse.SDL_GetWindowRelativeMouseMode(client.getWindow().handle());
            for (int i = 0; i < 20; i++) {
                float[] before = pointer();
                client.gui.setScreen(null);
                check(client.mouseHandler.isMouseGrabbed(), "close " + i + ": logical grab retained");
                check(!SDLMouse.SDL_GetWindowRelativeMouseMode(client.getWindow().handle()), "close " + i + ": OS cursor released");
                float[] closed = pointer();
                client.gui.setScreen(merchant);
                check(!client.mouseHandler.isMouseGrabbed(), "open " + i + ": logical grab released");
                check(!SDLMouse.SDL_GetWindowRelativeMouseMode(client.getWindow().handle()), "open " + i + ": OS cursor released");
                float[] opened = pointer();
                samples.add(Map.of("cycle", i, "before", before, "closed", closed, "opened", opened));
                check(Arrays.equals(before, closed) && Arrays.equals(before, opened), "cycle " + i + ": global desktop pointer unchanged");
            }
            float[] beforePacketClose = pointer();
            client.player.closeContainer();
            float[] afterPacketClose = pointer();
            samples.add(Map.of("phase", "close real merchant container", "before", beforePacketClose, "after", afterPacketClose));
            check(Arrays.equals(beforePacketClose, afterPacketClose), "real container close preserves global desktop pointer");
            // Clear only the logical grab while capture is active. No normal-mode OS regrab in this test.
            client.mouseHandler.releaseMouse();
            check(Arrays.equals(firstOpenBefore, pointer()), "test cleanup preserves desktop pointer");
            MineControlClient.javaMacros().stop(PROGRAM);
            check(client.player.getInventory().getSelectedSlot() >= 0, "player remains connected after menu close");
            stage = 6; return;
        }
        if (stage == 6 && !MineControlClient.inputCaptured()) {
            if (++stoppedTicks < 20) return;
            float[] afterStop = pointer();
            samples.add(Map.of("phase", "one second after macro stopped", "pointer", afterStop, "windowFocused", focused(client)));
            check(Arrays.equals(firstOpenBefore, afterStop), "macro stop and deferred cleanup preserve desktop pointer");
            check(!SDLMouse.SDL_GetWindowRelativeMouseMode(client.getWindow().handle()), "OS cursor still released after macro stop");
            report("passed", ""); stage = -2;
            client.stop();
        }
    }
    private static boolean focused(Minecraft client) {
        return (SDLVideo.SDL_GetWindowFlags(client.getWindow().handle()) & SDLVideo.SDL_WINDOW_INPUT_FOCUS) != 0;
    }
    private static float[] windowCenter(Minecraft client) {
        try (var stack = MemoryStack.stackPush()) {
            var x = stack.mallocInt(1); var y = stack.mallocInt(1);
            var w = stack.mallocInt(1); var h = stack.mallocInt(1);
            SDLVideo.SDL_GetWindowPosition(client.getWindow().handle(), x, y);
            SDLVideo.SDL_GetWindowSize(client.getWindow().handle(), w, h);
            return new float[]{x.get(0) + w.get(0) / 2f, y.get(0) + h.get(0) / 2f};
        }
    }
    private static float[] pointer() {
        try (var stack = MemoryStack.stackPush()) {
            var x = stack.mallocFloat(1); var y = stack.mallocFloat(1);
            SDLMouse.SDL_GetGlobalMouseState(x, y);
            return new float[]{x.get(0), y.get(0)};
        }
    }
    private void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
        checks.add(description);
    }
    private void report(String state, String error) {
        try {
            Files.writeString(config.resolve("merchant-cursor-test-report.json"), new GsonBuilder().setPrettyPrinting().create().toJson(
                    Map.of("state", state, "error", error, "checks", checks, "samples", samples)));
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
