package dev.minecontrol;

import com.google.gson.*;
import com.mojang.blaze3d.platform.InputConstants;
import dev.minecontrol.mixin.KeyboardInvoker;
import dev.minecontrol.mixin.MouseInvoker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import java.io.*;
import java.lang.reflect.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Runs only in a test client after config/input-capture-test.trigger is created in a loaded world. */
public final class InputCaptureClientTest implements ClientModInitializer {
    private final Path config = FabricLoader.getInstance().getConfigDir();
    private final List<String> passed = new ArrayList<>();
    private CompletableFuture<?> pending;
    private int stage, waitingTicks;
    private long started;
    private Controller controller;
    private int apiPort;
    private CompletableFuture<JsonObject> apiResponse;
    private KeyMapping stopKey;
    private String originalStop;
    private float originalYaw;
    private ProbeScreen probe;
    private final String program = "InputCaptureProbe.java";

    @Override public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try { tick(client); }
            catch (Throwable e) {
                MineControlClient.LOG.error("Input capture regression failed", e);
                MineControlClient.stopRunningMacros();
                restoreStopKey();
                writeReport("failed", e.toString());
                stage = -1;
            }
        });
    }
    private void tick(Minecraft client) throws Exception {
        if (stage < 0) return;
        if (stage == 0) {
            if (client.level == null || !Files.exists(config.resolve("input-capture-test.trigger"))) return;
            Files.delete(config.resolve("input-capture-test.trigger"));
            MineControlClient.javaMacros().resume();
            started = System.nanoTime();
            apiPort = Config.load(config.resolve("minecontrol.json")).port;
            controller = (Controller) field(MineControlClient.class, "controller").get(null);
            stopKey = (KeyMapping) field(MineControlClient.class, "stopMacro").get(null);
            originalStop = stopKey.saveString();
            Path source = config.resolve("InputCaptureProbe.java");
            Files.writeString(source, "class InputCaptureProbe { public static void main(String[] args) throws Exception { try (var mc = dev.minecontrol.sdk.MineControl.connect(Integer.parseInt(args[0]), dev.minecontrol.sdk.MineControl.MacroRole.EXECUTION, \"InputCaptureProbe\")) { while (!mc.stopRequested()) Thread.sleep(50); } } }");
            pending = MineControlClient.javaMacros().addFiles(List.of(source));
            stage = 1; return;
        }
        if (System.nanoTime() - started > TimeUnit.SECONDS.toNanos(30)) throw new AssertionError("Probe timed out at stage " + stage);
        if (pending != null) {
            if (!pending.isDone()) return;
            pending.get(); pending = null;
        }
        switch (stage) {
            case 1 -> {
                client.gui.setScreen(null);
                client.options.keyUp.setDown(true);
                rawButton(client, GLFW.GLFW_PRESS);
                check(MineControlClient.javaMacros().start(program), "Java macro started");
                stage = 2;
            }
            case 2 -> {
                if (!MineControlClient.inputCaptured()) return;
                MineControlClient.updateInputCapture();
                check(MineControlClient.inputCaptured(), "Java macro captures input");
                check(GLFW.glfwGetInputMode(client.getWindow().handle(), GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_NORMAL,
                        "OS cursor is visible and released while Java macro runs");
                check(client.mouseHandler.isMouseGrabbed(), "logical grab retained for macro actions");
                GLFW.glfwSetInputMode(client.getWindow().handle(), GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_DISABLED);
                client.mouseHandler.grabMouse();
                check(GLFW.glfwGetInputMode(client.getWindow().handle(), GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_NORMAL,
                        "vanilla regrab cannot hide cursor during macro");
                check(!client.options.keyUp.isDown() && !client.mouseHandler.isLeftPressed(), "pre-held physical inputs cleared");
                originalYaw = client.player.getYRot();
                rawKey(client, GLFW.GLFW_KEY_W, GLFW.GLFW_PRESS);
                rawKey(client, GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_PRESS);
                rawKey(client, GLFW.GLFW_KEY_T, GLFW.GLFW_PRESS);
                check(!client.options.keyUp.isDown() && client.gui.screen() == null, "physical movement and game shortcuts blocked");
                rawKey(client, GLFW.GLFW_KEY_F8, GLFW.GLFW_PRESS);
                check(client.gui.screen() instanceof MacroScreen && !MineControlClient.capturePhysicalInput(client.getWindow().handle()),
                        "physical F8 opens an operable macro console during execution");
                client.gui.setScreen(null);
                rawButton(client, GLFW.GLFW_PRESS);
                check(!client.mouseHandler.isLeftPressed(), "physical mouse click blocked");
                double x = client.mouseHandler.xpos(), y = client.mouseHandler.ypos();
                ((MouseInvoker) client.mouseHandler).minecontrol$cursor(client.getWindow().handle(), x + 200, y + 100);
                client.mouseHandler.handleAccumulatedMovement();
                check(client.mouseHandler.xpos() == x && client.player.getYRot() == originalYaw, "physical mouse motion blocked");
                int slot = client.player.getInventory().getSelectedSlot();
                invoke(client.mouseHandler, "onScroll", new Class<?>[]{long.class,double.class,double.class}, client.getWindow().handle(), 0d, 1d);
                check(client.player.getInventory().getSelectedSlot() == slot, "physical scroll blocked");
                pending = CompletableFuture.allOf(command("key.down", "key", "w"), command("mouse.down", "button", "left"),
                        command("mouse.move", "dx", 20, "dy", 0), command("key.tap", "key", "f2"));
                stage = 3;
            }
            case 3 -> {
                check(client.options.keyUp.isDown() && client.mouseHandler.isLeftPressed(), "simulated keyboard and mouse still work");
                check(client.player.getYRot() != originalYaw, "simulated look still works");
                rawKey(client, GLFW.GLFW_KEY_W, GLFW.GLFW_RELEASE);
                rawButton(client, GLFW.GLFW_RELEASE);
                check(client.options.keyUp.isDown() && client.mouseHandler.isLeftPressed(), "physical releases cannot cancel macro holds");
                check(InputConstants.isKeyDown(client.getWindow(), GLFW.GLFW_KEY_W), "polled keyboard state preserves simulated holds");
                probe = new ProbeScreen(); client.gui.setScreen(probe);
                invoke(client.keyboardHandler, "charTyped", new Class<?>[]{long.class,CharacterEvent.class}, client.getWindow().handle(), new CharacterEvent('x'));
                check(probe.text.getValue().equals("safe"), "physical text entry blocked");
                pending = CompletableFuture.allOf(command("key.up", "key", "w"), command("mouse.up", "button", "left"),
                        command("ui.type", "widget", 0, "text", "macro"), command("key.tap", "key", "f9"));
                stage = 4;
            }
            case 4 -> {
                check(probe.text.getValue().equals("macro"), "simulated UI typing still works");
                check(MineControlClient.inputCaptured(), "simulated stop key does not masquerade as physical stop");
                rawKey(client, GLFW.GLFW_KEY_F9, GLFW.GLFW_PRESS);
                waitingTicks = 0; stage = 5;
            }
            case 5 -> {
                if (MineControlClient.javaMacros().active()) { waitingTicks++; return; }
                check(!MineControlClient.inputCaptured(), "physical F9 stops Java macro");
                check(!client.mouseHandler.isLeftPressed() && !client.options.keyUp.isDown(), "stop releases simulated inputs");
                client.gui.setScreen(null);
                rawKey(client, GLFW.GLFW_KEY_W, GLFW.GLFW_PRESS);
                check(client.options.keyUp.isDown(), "manual input restored after stop");
                rawKey(client, GLFW.GLFW_KEY_W, GLFW.GLFW_RELEASE);
                stopKey.setKey(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_F10)); KeyMapping.resetMapping();
                MineControlClient.javaMacros().resume();
                pending = command("macro.run", "script", JsonParser.parseString("[{\"wait\":10000}]"));
                stage = 6;
            }
            case 6 -> {
                check(MineControlClient.inputCaptured() && controller.macroRunning(), "JSON macro captures input");
                check(GLFW.glfwGetInputMode(client.getWindow().handle(), GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_NORMAL,
                        "JSON macro releases OS cursor");
                check(MineControlClient.stopKeyLabel().contains("F10"), "HUD follows remapped stop key");
                rawKey(client, GLFW.GLFW_KEY_F9, GLFW.GLFW_PRESS);
                check(controller.macroRunning(), "old stop key no longer triggers after remapping");
                MineControlClient.pollStopShortcut(key -> key == GLFW.GLFW_KEY_F10, button -> false);
                check(!controller.macroRunning(), "raw stop polling works independently of keyboard callbacks");
                MineControlClient.javaMacros().resume();
                pending = command("macro.run", "script", JsonParser.parseString("[{\"wait\":10000}]"));
                stage = 7;
            }
            case 7 -> {
                rawKey(client, GLFW.GLFW_KEY_F10, GLFW.GLFW_PRESS);
                check(!controller.macroRunning(), "remapped physical stop key stops JSON macro");
                stopKey.setKey(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_UNKNOWN)); KeyMapping.resetMapping();
                MineControlClient.javaMacros().resume();
                pending = command("macro.run", "script", JsonParser.parseString("[{\"wait\":10000}]"));
                stage = 8;
            }
            case 8 -> {
                check(MineControlClient.stopKeyLabel().equals("F9"), "unbound stop key advertises F9 fallback");
                MineControlClient.pollStopShortcut(key -> key == GLFW.GLFW_KEY_F9, button -> false);
                check(!controller.macroRunning(), "unbound stop key still polls physical F9");
                stage = 9;
            }
            case 9 -> {
                check(!MineControlClient.inputCaptured(), "capture fully released after stop");
                int expected = GLFW.glfwGetWindowAttrib(client.getWindow().handle(), GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE
                        ? GLFW.GLFW_CURSOR_DISABLED : GLFW.GLFW_CURSOR_NORMAL;
                check(GLFW.glfwGetInputMode(client.getWindow().handle(), GLFW.GLFW_CURSOR) == expected,
                        "cursor capture restored only when game has focus");
                client.options.keyUp.setDown(true);
                apiBlock(true, 10);
            }
            case 10 -> {
                checkApiState(true, true);
                check(!client.options.keyUp.isDown(), "API block clears a pre-held key");
                rawKey(client, GLFW.GLFW_KEY_W, GLFW.GLFW_PRESS);
                rawKey(client, GLFW.GLFW_KEY_T, GLFW.GLFW_PRESS);
                rawButton(client, GLFW.GLFW_PRESS);
                check(!client.options.keyUp.isDown() && !client.mouseHandler.isLeftPressed() && client.gui.screen() == null,
                        "API block intercepts physical keyboard, chat and mouse");
                pending = command("key.tap", "key", "f2");
                stage = 11;
            }
            case 11 -> apiBlock(false, 12);
            case 12 -> {
                checkApiState(false, false);
                rawKey(client, GLFW.GLFW_KEY_W, GLFW.GLFW_PRESS);
                check(client.options.keyUp.isDown(), "another TCP connection restores physical input");
                rawKey(client, GLFW.GLFW_KEY_W, GLFW.GLFW_RELEASE);
                apiBlock(true, 13);
            }
            case 13 -> {
                checkApiState(true, true);
                MineControlClient.javaMacros().resume();
                pending = command("macro.run", "script", JsonParser.parseString("[{\"wait\":10000}]"));
                stage = 14;
            }
            case 14 -> {
                check(controller.macroRunning(), "macro runs alongside API block");
                pending = command("key.tap", "key", "f2");
                stage = 15;
            }
            case 15 -> apiBlock(false, 16);
            case 16 -> {
                checkApiState(false, true);
                apiBlock(true, 17);
            }
            case 17 -> {
                checkApiState(true, true);
                pending = command("macro.stop");
                stage = 18;
            }
            case 18 -> {
                check(!controller.macroRunning() && MineControlClient.inputCaptured(), "API block outlives macro execution");
                rawKey(client, GLFW.GLFW_KEY_F9, GLFW.GLFW_PRESS);
                check(!MineControlClient.inputCaptured(), "physical F9 clears API block");
                restoreStopKey();
                writeReport("passed", "");
                MineControlClient.LOG.info("Input capture in-client checks passed: {}", passed);
                stage = -1;
            }
        }
    }
    private void apiBlock(boolean blocked, int nextStage) {
        apiResponse = CompletableFuture.supplyAsync(() -> {
            try (var socket = new Socket("127.0.0.1", apiPort)) {
                socket.setSoTimeout(5000);
                var request = new JsonObject();
                request.addProperty("id", "api-input-block");
                request.addProperty("command", "input.block");
                request.addProperty("blocked", blocked);
                socket.getOutputStream().write((request + "\n").getBytes(StandardCharsets.UTF_8));
                var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                var response = JsonParser.parseString(reader.readLine()).getAsJsonObject();
                if (!response.get("ok").getAsBoolean()) throw new AssertionError(response);
                return response.getAsJsonObject("result");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        pending = apiResponse;
        stage = nextStage;
    }
    private void checkApiState(boolean requested, boolean effective) {
        var result = apiResponse.join();
        check(result.get("requestedBlocked").getAsBoolean() == requested
                        && result.get("effectiveBlocked").getAsBoolean() == effective
                        && MineControlClient.inputCaptured() == effective,
                "TCP input.block returns requested=" + requested + ", effective=" + effective);
    }
    private CompletableFuture<JsonObject> command(String command, Object... values) {
        var request = new JsonObject(); request.addProperty("id", "input-capture-test"); request.addProperty("command", command);
        request.addProperty("_internal_macro", true); // Trusted in-client probe emulates executor-origin input.
        var gson = new Gson();
        for (int i=0;i<values.length;i+=2) request.add((String) values[i], gson.toJsonTree(values[i+1]));
        return controller.submit(request).thenApply(response -> {
            if (!response.get("ok").getAsBoolean()) throw new AssertionError(response);
            return response;
        });
    }
    private void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        passed.add(label);
    }
    private void restoreStopKey() {
        if (stopKey != null && originalStop != null) { stopKey.setKey(InputConstants.getKey(originalStop)); KeyMapping.resetMapping(); }
    }
    private void writeReport(String state, String error) {
        var result = new JsonObject(); result.addProperty("state", state); result.addProperty("error", error);
        result.add("checks", new Gson().toJsonTree(passed));
        try { Files.writeString(config.resolve("input-capture-test-report.json"), new GsonBuilder().setPrettyPrinting().create().toJson(result)); }
        catch (Exception e) { throw new RuntimeException(e); }
    }
    private static Field field(Class<?> owner, String name) throws Exception {
        Field result = owner.getDeclaredField(name); result.setAccessible(true); return result;
    }
    private static void invoke(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, types); method.setAccessible(true); method.invoke(target, args);
    }
    private static void rawKey(Minecraft client, int key, int action) {
        ((KeyboardInvoker) client.keyboardHandler).minecontrol$key(client.getWindow().handle(), action, new KeyEvent(key,0,0));
    }
    private static void rawButton(Minecraft client, int action) {
        ((MouseInvoker) client.mouseHandler).minecontrol$button(client.getWindow().handle(), new MouseButtonInfo(0,0), action);
    }
    private static final class ProbeScreen extends Screen {
        EditBox text;
        ProbeScreen() { super(Component.literal("Input capture regression")); }
        @Override protected void init() {
            text = addRenderableWidget(new EditBox(font, 20, 80, 160, 20, Component.literal("Probe text")));
            text.setValue("safe"); setInitialFocus(text);
        }
        @Override public boolean isPauseScreen() { return false; }
    }
}
