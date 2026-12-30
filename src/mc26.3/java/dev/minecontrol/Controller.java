package dev.minecontrol;

import com.google.gson.*;
import dev.minecontrol.mixin.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.*;
import java.util.concurrent.*;

public final class Controller {
    private final Minecraft client;
    private final Config config;
    private final Queue<Job> queue = new ConcurrentLinkedQueue<>();
    private final List<Job> waits = new ArrayList<>();
    private record HeldKey(long expiresAt, boolean asPhysical) {}
    private final Map<Integer, HeldKey> keys = new ConcurrentHashMap<>();
    private final Map<Integer, Long> buttons = new HashMap<>();
    private final MacroEngine macro = new MacroEngine(this::reset);
    private long tick;
    private long macroTick, lastTickNanos = System.nanoTime();
    private boolean wasWorldReady;
    private boolean hadWorld;
    private volatile boolean stopped;
    private record Job(JsonObject request, CompletableFuture<JsonObject> future, long expires) {}
    private static final class CommandError extends RuntimeException {
        final String code;
        CommandError(String code, String message) { super(message); this.code = code; }
    }
    public Controller(Minecraft client, Config config) { this.client = client; this.config = config; }
    public CompletableFuture<JsonObject> submit(JsonObject request) {
        var future = new CompletableFuture<JsonObject>();
        if (stopped) future.complete(LocalServer.error(request.get("id"), "STOPPED", "Service stopped"));
        else queue.add(new Job(request, future, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.requestTimeoutMs)));
        return future;
    }
    public boolean isHeld(long window, int key) { return client.getWindow().handle() == window && keys.containsKey(key); }
    private final BlockDetection blockDetection = new BlockDetection();
    private final MacroCoordinator coordinator = new MacroCoordinator(this::stopMacros, macro::running);
    public MacroCoordinator coordinator() { return coordinator; }
    public boolean macroRunning() { return macro.running(); }
    public void stopMacros() { macro.stop(); reset(); }
    public void tick() {
        long now = System.nanoTime();
        long elapsed = Math.max(0, now - lastTickNanos);
        lastTickNanos = now;
        boolean ready = worldReady();
        tick++;
        // Also observe world unloading instead of relying only on disconnect callbacks.
        boolean hasWorld = client.level != null;
        if (hadWorld && !hasWorld) coordinator.worldExited("退出世界");
        hadWorld = hasWorld;
        coordinator.tick();
        MineControlClient.updateInputCapture();

        for (int key : new ArrayList<>(keys.keySet())) if (tick >= keys.get(key).expiresAt()) keyState(key, false, 0, false);
        for (int button : new ArrayList<>(buttons.keySet())) if (tick >= buttons.get(button)) buttonState(button, false, 0);
        // Focus changes and screens can reset bindings. Reassert only our held inputs.
        for (int key : keys.keySet()) KeyMapping.set(InputConstants.getKey(new net.minecraft.client.input.KeyEvent(key, 0, 0)), true);
        for (int button : buttons.keySet()) KeyMapping.set(InputConstants.Type.MOUSE.getOrCreate(button), true);
        Job job;
        while ((job = queue.poll()) != null) {
            if (job.future.isDone()) continue;
            if (System.nanoTime() >= job.expires) { job.future.complete(LocalServer.error(job.request.get("id"), "TIMEOUT", "Request expired before execution")); continue; }
            run(job);
        }
        for (ListIterator<Job> it = waits.listIterator(); it.hasNext();) {
            Job waiting = it.next();
            if (waiting.future.isDone()) { it.remove(); continue; }
            if (waiting.request.has("_internal_macro") && (!ready || !wasWorldReady)) {
                waiting = new Job(waiting.request, waiting.future, waiting.expires + elapsed);
                it.set(waiting);
                if (!ready) continue;
            }
            if (screenMatches(string(waiting.request, "screen"))) {
                waiting.future.complete(success(waiting.request, status())); it.remove();
            } else if (System.nanoTime() >= waiting.expires) {
                waiting.future.complete(LocalServer.error(waiting.request.get("id"), "TIMEOUT", "Screen did not appear")); it.remove();
            }
        }
        if (ready) macro.tick(++macroTick, this::macroSnapshot, this::macroCommand);
        wasWorldReady = ready;
    }
    private boolean worldReady() {
        return client.player != null && client.level != null && !loadingScreen();
    }
    private boolean loadingScreen() { return client.gui.screen() instanceof net.minecraft.client.gui.screens.LevelLoadingScreen; }
    public void worldExited() { coordinator.enqueueWorldExit("连接断开或退出世界"); }
    private static boolean needsWorld(String command) {
        return Set.of("position", "observe", "inventory", "inventory.swap_hotbar", "container", "menu.snapshot", "menu.click", "menu.lock_select", "menu.lock_take", "players.nearby", "region.query", "signs.query", "detection.scan", "detection.mark", "chat.command", "chat.local").contains(command)
                || command.startsWith("key.") || command.startsWith("mouse.") || command.startsWith("container.");
    }
    private CompletableFuture<JsonObject> macroCommand(JsonObject request) {
        var future = new CompletableFuture<JsonObject>();
        request.addProperty("_internal_macro", true);
        run(new Job(request, future, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.requestTimeoutMs)));
        return future;
    }
    private void run(Job job) {
        JsonObject request = job.request;
        try {
            String command = string(request, "command");
            boolean internal = request.has("_internal_macro");
            boolean asPhysical = false;
            if (command.startsWith("key.") && request.has("as_physical")) {
                var mode = request.get("as_physical");
                if (!command.equals("key.tap") || !mode.isJsonPrimitive() || !mode.getAsJsonPrimitive().isBoolean())
                    throw fail("INVALID_ARGUMENT", "as_physical must be a boolean on key.tap");
                asPhysical = mode.getAsBoolean();
            }
            if (!internal && !request.has("macro_token") && coordinator.executing()) {
                if (asPhysical && worldReady() && MineControlClient.handleMacroSettingsKey(
                        client.getWindow().handle(), keyCode(string(request, "key")))) {
                    job.future.complete(success(request, status()));
                    return;
                }
                if (client.gui.screen() instanceof MacroSettingsScreen
                        && Set.of("ui.click", "ui.set", "ui.type").contains(command)) {
                    widgetCommand(request, command);
                    job.future.complete(success(request, status()));
                    return;
                }
            }
            JsonElement managed = coordinator.handle(request, internal);
            if (managed != null) { job.future.complete(success(request, managed)); return; }
            // Explicit rejection before any game side effect: safe for the SDK to retry.
            // Menu input is valid before joining a world; terrain loading still blocks it.
            boolean menuInput = (command.startsWith("key.") || command.startsWith("mouse."))
                    && client.gui.screen() != null && !loadingScreen();
            if ((needsWorld(command) && !worldReady() && !menuInput) || (command.startsWith("ui.") && loadingScreen())) throw fail("WORLD_LOADING", "等待世界加载完成，操作尚未执行");
            JsonElement result;
            switch (command) {
                case "ping" -> { var pong = new JsonObject(); pong.addProperty("pong", true); pong.addProperty("protocol", 1); result = pong; }
                case "status" -> result = status();
                case "position" -> result = position();
                case "players.nearby" -> {
                    if (client.player == null || client.level == null) throw fail("NO_WORLD", "No player world loaded");
                    double radius = number(request, "radius");
                    if (radius <= 0 || radius > 128) throw fail("INVALID_ARGUMENT", "radius must be in (0, 128]");
                    var players = new JsonArray();
                    for (var player : client.level.players()) {
                        if (player.getUUID().equals(client.player.getUUID()) || !player.isAlive() || player.isSpectator()) continue;
                        double distanceSquared = player.distanceToSqr(client.player);
                        if (distanceSquared > radius * radius) continue;
                        var entry = new JsonObject();
                        entry.addProperty("uuid", player.getUUID().toString());
                        entry.addProperty("name", player.getName().getString());
                        entry.addProperty("distance", Math.sqrt(distanceSquared));
                        players.add(entry);
                    }
                    result = players;
                }
                case "chat.local" -> {
                    if (client.player == null || client.level == null) throw fail("NO_WORLD", "No player world loaded");
                    String text=string(request,"text");
                    if(text.isBlank()||text.length()>300||text.chars().anyMatch(Character::isISOControl))
                        throw fail("INVALID_ARGUMENT","Invalid local chat message");
                    client.gui.chatListener().handleSystemMessage(net.minecraft.network.chat.Component.literal(text),false);
                    var shown=new JsonObject();shown.addProperty("shown",true);result=shown;
                }
                case "chat.command" -> {
                    if (client.player == null || client.level == null) throw fail("NO_WORLD", "No player world loaded");
                    String text = string(request, "text").strip();
                    if (text.startsWith("/")) text = text.substring(1);
                    if (text.isBlank() || text.length() > 256 || text.chars().anyMatch(Character::isISOControl))
                        throw fail("INVALID_ARGUMENT", "Invalid chat command");
                    client.player.connection.sendCommand(text);
                    var sent = new JsonObject();
                    sent.addProperty("sent", true);
                    result = sent;
                }
                case "inventory" -> {
                    if (client.player == null || client.level == null) throw fail("NO_WORLD", "No player world loaded");
                    result = Observation.inventory(client, tick);
                }
                case "inventory.swap_hotbar" -> {
                    InventoryHotbar.swap(client, integer(request, "slot"), integer(request, "hotbar"),
                            string(request, "item"));
                    result = Observation.inventory(client, tick);
                }
                case "menu.snapshot" -> result = MenuAccess.snapshot(client, client.gui.screen(), tick);
                case "menu.lock_select", "menu.lock_take" -> {
                    MenuAccess.lockTrade(client, client.gui.screen(), integer(request,"container_id"),integer(request,"state_id"),
                        integer(request,"offer"),integer(request,"uses"),command.equals("menu.lock_take"));
                    result=status();
                }
                case "menu.click" -> {
                    MenuAccess.click(client, client.gui.screen(), integer(request, "container_id"), integer(request, "state_id"),
                            string(request, "title"), integer(request, "slot"), string(request, "expected_name"));
                    result = status();
                }
                case "container" -> result = chestSnapshot();
                case "container.deposit" -> {
                    var menu = chestMenu();
                    int slot = integer(request, "slot");
                    if (integer(request, "container_id") != menu.containerId || integer(request, "state_id") != menu.getStateId())
                        throw fail("STALE_CONTAINER", "Container changed; read a new snapshot");
                    if (slot < 0 || slot >= menu.slots.size()) throw fail("INVALID_ARGUMENT", "Invalid slot");
                    var source = menu.slots.get(slot);
                    if (source.container != client.player.getInventory() || source.getContainerSlot() < 9 || source.getContainerSlot() >= 36)
                        throw fail("FORBIDDEN", "Only main inventory slots 9..35 may be deposited");
                    if (!menu.getCarried().isEmpty()) throw fail("CURSOR_OCCUPIED", "Cursor must be empty");
                    client.gameMode.handleContainerInput(menu.containerId, slot, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, client.player);
                    result = chestSnapshot();
                }
                case "container.close" -> {
                    var menu = chestMenu();
                    if (integer(request, "container_id") != menu.containerId) throw fail("STALE_CONTAINER", "Container changed");
                    client.player.closeContainer(); result = status();
                }
                case "region.query" -> result = region(request);
                case "signs.query" -> result = signs(request);
                case "detection.scan" -> result = blockDetection.scan(client, request, coordinator);
                case "detection.mark" -> result = BlockDetection.mark(client, request);
                case "observe" -> {
                    try { result = Observation.capture(client, tick); }
                    catch (IllegalStateException e) { throw fail("OBSERVATION_FAILED", e.getMessage()); }
                }
                case "macro.run" -> {
                    if (!request.has("script") || !request.get("script").isJsonArray()) throw fail("INVALID_ARGUMENT", "script must be an array");
                    macro.start(request.getAsJsonArray("script"));
                    MineControlClient.updateInputCapture(); result = macro.status();
                }
                case "macro.status" -> result = macro.status();
                case "macro.stop" -> { macro.stop(); result = macro.status(); }
                case "input.block" -> {
                    JsonElement value = request.get("blocked");
                    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
                        throw fail("INVALID_ARGUMENT", "blocked must be a boolean");
                    boolean blocked = value.getAsBoolean();
                    MineControlClient.setApiInputBlocked(blocked);
                    var capture = new JsonObject();
                    capture.addProperty("requestedBlocked", blocked);
                    capture.addProperty("effectiveBlocked", MineControlClient.inputCaptured());
                    result = capture;
                }
                case "input.reset" -> { macro.stop(); reset(); result = status(); }
                case "key.tap", "key.down", "key.up", "key.hold" -> {
                    int key = keyCode(string(request, "key"));
                    boolean down = !command.equals("key.up");
                    int duration = command.equals("key.tap") ? 1 : command.equals("key.hold") ? duration(request) : config.maxHoldTicks;
                    if (down && keys.containsKey(key)) {
                        if (!command.equals("key.hold") || !request.has("renew") || !request.get("renew").getAsBoolean())
                            throw fail("INPUT_HELD", "Key is already held; release it first");
                        // Extend the lease without generating release/press events.
                        keys.put(key, new HeldKey(tick + duration, keys.get(key).asPhysical()));
                        result = status();
                        break;
                    }
                    keyState(key, down, duration, asPhysical); result = status();
                }
                case "mouse.click", "mouse.down", "mouse.up", "mouse.hold" -> {
                    int button = switch (string(request, "button").toLowerCase(Locale.ROOT)) {
                        case "left" -> InputConstants.MOUSE_BUTTON_LEFT; case "right" -> InputConstants.MOUSE_BUTTON_RIGHT; default -> throw fail("INVALID_ARGUMENT", "button must be left or right");
                    };
                    boolean down = !command.equals("mouse.up");
                    int duration = command.equals("mouse.click") ? 1 : command.equals("mouse.hold") ? duration(request) : config.maxHoldTicks;
                    if (down && buttons.containsKey(button)) throw fail("INPUT_HELD", "Mouse button is already held");
                    buttonState(button, down, duration); result = status();
                }
                case "mouse.goto" -> { gotoGui(number(request, "x"), number(request, "y")); result = status(); }
                case "mouse.move" -> {
                    double dx = number(request, "dx"), dy = number(request, "dy");
                    if (client.gui.screen() != null) gotoGui(guiX() + dx, guiY() + dy);
                    else {
                        if (client.player == null) throw fail("NO_WORLD", "No player loaded");
                        double sensitivity = client.options.sensitivity().get() * 0.6 + 0.2;
                        double scale = sensitivity * sensitivity * sensitivity * 8.0;
                        client.player.turn(dx * scale * (client.options.invertMouseX().get() ? -1 : 1), dy * scale * (client.options.invertMouseY().get() ? -1 : 1));
                    }
                    result = status();
                }
                case "ui.list" -> result = listWidgets();
                case "ui.click", "ui.set", "ui.type" -> { widgetCommand(request, command); result = status(); }
                case "wait.screen" -> {
                    string(request, "screen");
                    int timeout = request.has("timeout_ms") ? integer(request, "timeout_ms") : config.requestTimeoutMs - 100;
                    if (timeout < 1 || timeout >= config.requestTimeoutMs) throw fail("INVALID_ARGUMENT", "timeout_ms must be positive and below requestTimeoutMs");
                    waits.add(new Job(request, job.future, Math.min(job.expires, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout)))); return;
                }
                default -> throw fail("UNKNOWN_COMMAND", "Unknown command: " + command);
            }
            job.future.complete(success(request, result));
        } catch (MacroCoordinator.Error e) { job.future.complete(LocalServer.error(request.get("id"), e.code, e.getMessage())); }
        catch (RegionQuery.Error e) { job.future.complete(LocalServer.error(request.get("id"), e.code, e.getMessage())); }
        catch (CommandError e) { job.future.complete(LocalServer.error(request.get("id"), e.code, e.getMessage())); }
        catch (IllegalArgumentException | IllegalStateException e) { job.future.complete(LocalServer.error(request.get("id"), "INVALID_ARGUMENT", e.getMessage())); }
        catch (Exception e) { MineControlClient.LOG.error("Command failed", e); job.future.complete(LocalServer.error(request.get("id"), "INTERNAL_ERROR", "See client log")); }
    }
    private int duration(JsonObject r) {
        int value = integer(r, "ticks");
        if (value < 1 || value > config.maxHoldTicks) throw fail("INVALID_ARGUMENT", "ticks must be 1.." + config.maxHoldTicks);
        return value;
    }
    private net.minecraft.world.inventory.ChestMenu chestMenu() {
        if (client.player == null || !(client.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu menu)
                || menu.getRowCount() != 6 || client.gui.screen() == null)
            throw fail("NO_LARGE_CHEST", "An open 54-slot chest is required");
        return menu;
    }
    private JsonObject chestSnapshot() {
        var menu = chestMenu(); var result = new JsonObject();
        result.addProperty("container_id", menu.containerId); result.addProperty("state_id", menu.getStateId());
        result.addProperty("size", 54); result.addProperty("cursor_empty", menu.getCarried().isEmpty());
        var slots = new JsonArray();
        for (int i=0; i<menu.slots.size(); i++) {
            var slot = menu.slots.get(i); var entry = new JsonObject();
            entry.addProperty("slot", i);
            entry.addProperty("inventory_slot", slot.container == client.player.getInventory() ? slot.getContainerSlot() : -1);
            entry.addProperty("id", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(slot.getItem().getItem()).toString());
            entry.addProperty("count", slot.getItem().getCount());
            entry.addProperty("max_count", slot.getItem().getMaxStackSize()); slots.add(entry);
        }
        result.add("slots", slots); return result;
    }
    private int mods() {
        int mods = 0;
        if (held(InputConstants.KEY_LSHIFT, InputConstants.KEY_RSHIFT)) mods |= InputConstants.MOD_SHIFT;
        if (held(InputConstants.KEY_LCONTROL, InputConstants.KEY_RCONTROL)) mods |= InputConstants.MOD_CONTROL;
        if (held(InputConstants.KEY_LALT, InputConstants.KEY_RALT)) mods |= InputConstants.MOD_ALT;
        if (held(InputConstants.KEY_LGUI, InputConstants.KEY_RGUI)) mods |= InputConstants.MOD_SUPER;
        return mods;
    }
    private boolean held(int a, int b) { return InputConstants.isKeyDown(a) || InputConstants.isKeyDown(b); }
    private void keyState(int key, boolean down, int ticks, boolean asPhysical) {
        var held = down ? new HeldKey(tick + ticks, asPhysical) : keys.remove(key);
        if (held == null) return;
        if (down) keys.put(key, held);
        Runnable event = () -> ((KeyboardInvoker) client.keyboardHandler).minecontrol$key(client.getWindow().handle(),
                down ? InputConstants.PRESS : InputConstants.RELEASE, new net.minecraft.client.input.KeyEvent(key, org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyFromScancode(key, (short) mods(), false), mods()));
        if (held.asPhysical()) event.run();
        else SimulatedInput.run(event);
    }
    private void buttonState(int button, boolean down, int ticks) {
        if (down) buttons.put(button, tick + ticks); else if (buttons.remove(button) == null) return;
        SimulatedInput.run(() -> ((MouseInvoker) client.mouseHandler).minecontrol$button(client.getWindow().handle(),
                new net.minecraft.client.input.MouseButtonInfo(button, mods()), down ? InputConstants.PRESS : InputConstants.RELEASE));
    }
    private void reset() {
        for (int key : new ArrayList<>(keys.keySet())) keyState(key, false, 0, false);
        for (int button : new ArrayList<>(buttons.keySet())) buttonState(button, false, 0);
    }
    public void stop() {
        coordinator.emergency("客户端退出");
        stopped = true; macro.stop(); reset();
        for (Job job : queue) job.future.complete(LocalServer.error(job.request.get("id"), "STOPPED", "Service stopped"));
        for (Job job : waits) job.future.complete(LocalServer.error(job.request.get("id"), "STOPPED", "Service stopped"));
        queue.clear(); waits.clear();
    }
    private double guiX() { return client.mouseHandler.xpos() * client.getWindow().getGuiScaledWidth() / client.getWindow().getScreenWidth(); }
    private double guiY() { return client.mouseHandler.ypos() * client.getWindow().getGuiScaledHeight() / client.getWindow().getScreenHeight(); }
    private void gotoGui(double x, double y) {
        if (client.gui.screen() == null) throw fail("NO_SCREEN", "GUI coordinates require an open screen");
        var window = client.getWindow();
        if (x < 0 || y < 0 || x >= window.getGuiScaledWidth() || y >= window.getGuiScaledHeight()) throw fail("INVALID_ARGUMENT", "Coordinates outside GUI");
        SimulatedInput.run(() -> ((MouseInvoker) client.mouseHandler).minecontrol$cursor(window.handle(),
                x * window.getScreenWidth() / window.getGuiScaledWidth(), y * window.getScreenHeight() / window.getGuiScaledHeight(), 0, 0));
    }
    private List<AbstractWidget> widgets() {
        if (client.gui.screen() == null) throw fail("NO_SCREEN", "No screen open");
        List<AbstractWidget> widgets = new ArrayList<>();
        collect(client.gui.screen(), widgets, Collections.newSetFromMap(new IdentityHashMap<>()));
        return widgets;
    }
    private void collect(ContainerEventHandler parent, List<AbstractWidget> result, Set<GuiEventListener> seen) {
        for (GuiEventListener element : parent.children()) {
            if (!seen.add(element)) continue;
            if (element instanceof AbstractWidget widget) result.add(widget);
            if (element instanceof ContainerEventHandler nested) collect(nested, result, seen);
        }
    }
    private JsonArray listWidgets() {
        var array = new JsonArray(); var widgets = widgets();
        for (int i = 0; i < widgets.size(); i++) {
            var w = widgets.get(i); var item = new JsonObject();
            item.addProperty("id", i); item.addProperty("type", w.getClass().getSimpleName()); item.addProperty("label", w.getMessage().getString());
            item.addProperty("enabled", w.active); item.addProperty("visible", w.visible);
            item.addProperty("x", w.getX()); item.addProperty("y", w.getY()); item.addProperty("width", w.getWidth()); item.addProperty("height", w.getHeight());
            if (w instanceof EditBox text) { item.addProperty("editable", ((TextFieldAccessor) text).minecontrol$editable()); item.addProperty("text", text.getValue()); }
            Boolean value = booleanValue(w);
            if (value != null) item.addProperty("value", value);
            array.add(item);
        }
        return array;
    }
    private void widgetCommand(JsonObject request, String command) {
        var widgets = widgets(); int id = integer(request, "widget");
        if (id < 0 || id >= widgets.size()) throw fail("STALE_WIDGET", "Widget ID not in current screen; run ui list");
        AbstractWidget widget = widgets.get(id);
        if (!widget.active || !widget.visible) throw fail("DISABLED_WIDGET", "Widget is disabled or hidden");
        if (command.equals("ui.type")) {
            if (!(widget instanceof EditBox text)) throw fail("UNSUPPORTED_WIDGET", "Widget is not a text field");
            if (!((TextFieldAccessor) text).minecontrol$editable()) throw fail("READ_ONLY", "Text field is read only");
            String value = string(request, "text");
            String mode = request.has("mode") ? string(request, "mode") : "replace";
            if (mode.equals("replace")) text.setValue(value);
            else if (mode.equals("append")) { text.setValue(text.getValue() + value); }
            else throw fail("INVALID_ARGUMENT", "mode must be replace or append");
            client.gui.screen().setFocused(text); text.setFocused(true); return;
        }
        if (command.equals("ui.set")) {
            Boolean current = booleanValue(widget);
            if (current == null) throw fail("UNSUPPORTED_WIDGET", "ui set requires a checkbox or a boolean cycling button");
            if (!request.has("value") || !request.get("value").isJsonPrimitive() || !request.get("value").getAsJsonPrimitive().isBoolean()) throw fail("INVALID_ARGUMENT", "value must be boolean");
            if (current == request.get("value").getAsBoolean()) return;
        }
        double x = widget.getX() + widget.getWidth() / 2.0, y = widget.getY() + widget.getHeight() / 2.0;
        var screen = client.gui.screen();
        if (!screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, mods())), false)) throw fail("UNSUPPORTED_WIDGET", "Widget did not accept click; use mouse coordinates");
        screen.mouseReleased(new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, mods())));
        if (command.equals("ui.set") && !Objects.equals(booleanValue(widget), request.get("value").getAsBoolean()))
            throw fail("UNSUPPORTED_WIDGET", "Widget did not reach requested boolean value");
    }
    private Boolean booleanValue(AbstractWidget widget) {
        if (widget instanceof Checkbox checkbox) return checkbox.selected();
        if (widget instanceof CycleButton<?> cycling && cycling.getValue() instanceof Boolean value) return value;
        return null;
    }
    private boolean screenMatches(String name) {
        if (name.equalsIgnoreCase("none")) return client.gui.screen() == null;
        return client.gui.screen() != null && (client.gui.screen().getClass().getName().equals(name) || client.gui.screen().getClass().getSimpleName().equals(name));
    }
    private JsonObject position() {
        if (client.player == null || client.level == null) throw fail("NO_WORLD", "No player world loaded");
        var r = new JsonObject(); r.addProperty("tick", tick); r.addProperty("dimension", client.level.dimension().identifier().toString());
        r.addProperty("x", client.player.getX()); r.addProperty("y", client.player.getY()); r.addProperty("z", client.player.getZ());
        var block = new JsonObject(); block.addProperty("x", (int)Math.floor(client.player.getX()));
        block.addProperty("y", (int)Math.floor(client.player.getY())); block.addProperty("z", (int)Math.floor(client.player.getZ()));
        r.add("block", block); r.addProperty("yaw", client.player.getYRot()); r.addProperty("pitch", client.player.getXRot());
        return r;
    }
    private JsonObject signs(JsonObject request) {
        if (client.level == null) throw fail("NO_WORLD", "No client world loaded");
        var range = SignQuery.parse(request);
        return SignQuery.scan(range, client.level.getMinY(), client.level.getMaxY() + 1, (cx,cz) -> client.level.isLoaded(new net.minecraft.core.BlockPos(cx * 16, client.level.getMinY(), cz * 16)), (x,y,z) -> {
            var pos = new net.minecraft.core.BlockPos(x,y,z);
            if (!(client.level.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.SignBlockEntity sign)) return null;
            var entry = new JsonObject();
            entry.addProperty("id", net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(client.level.getBlockState(pos).getBlock()).toString());
            for (boolean front : new boolean[]{true, false}) {
                var lines = new JsonArray();
                for (var message : sign.getText(front ? net.minecraft.world.level.block.entity.SignTextSlot.FRONT : net.minecraft.world.level.block.entity.SignTextSlot.BACK).getMessages(false)) lines.add(message.getString());
                entry.add(front ? "front" : "back", lines);
            }
            return entry;
        }, client.level.dimension().identifier().toString(), tick);
    }
    private JsonObject region(JsonObject request) {
        var range = RegionQuery.parse(request);
        if (client.level == null) throw fail("NO_WORLD", "No client world loaded");
        return RegionQuery.scan(range, client.level.getMinY(), client.level.getMaxY() + 1, (cx,cz) -> client.level.isLoaded(new net.minecraft.core.BlockPos(cx * 16, client.level.getMinY(), cz * 16)), (x,y,z) -> {
            var state = client.level.getBlockState(new net.minecraft.core.BlockPos(x,y,z));
            if (state.isAir()) return null;
            String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            var properties = new TreeMap<String,String>(); state.getValues().forEach(value -> properties.put(value.property().getName(), value.valueName()));
            var line = new StringBuilder(id);
            properties.forEach((key,value) -> line.append("   ").append(key).append('=').append(value));
            if(request.has("mining_metadata") && request.get("mining_metadata").getAsBoolean()) {
                var pos=new net.minecraft.core.BlockPos(x,y,z);
                var entity=client.level.getBlockEntity(pos);
                line.append("   _mc_hardness=").append(state.getDestroySpeed(client.level,pos));
                line.append("   _mc_container=").append(entity instanceof net.minecraft.world.Container || entity instanceof net.minecraft.world.MenuProvider);
                line.append("   _mc_falling=").append(state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock);
                line.append("   _mc_top_full=").append(net.minecraft.world.level.block.Block.isFaceFull(state.getCollisionShape(client.level,pos),net.minecraft.core.Direction.UP));
            }
            return line.toString();
        }, client.level.dimension().identifier().toString(), tick);
    }
    private JsonObject macroSnapshot() {
        var result = status();
        result.add("observe", Observation.capture(client, tick));
        return result;
    }
    private JsonObject status() {
        var result = new JsonObject();
        if (client.gui.screen() == null) result.add("screen", JsonNull.INSTANCE); else result.addProperty("screen", client.gui.screen().getClass().getName());
        result.addProperty("world_loaded", client.level != null);
        if(client.level != null) result.addProperty("world", BlockDetection.world(client));
        result.addProperty("window_focused", client.getWindow().isFocused());
        result.addProperty("background_control", config.backgroundControl);
        result.addProperty("cursor_locked", client.mouseHandler.isMouseGrabbed()); result.addProperty("tick", tick);
        result.addProperty("gui_width", client.getWindow().getGuiScaledWidth()); result.addProperty("gui_height", client.getWindow().getGuiScaledHeight());
        result.addProperty("cursor_x", guiX()); result.addProperty("cursor_y", guiY());
        result.add("held_keys", new Gson().toJsonTree(new TreeSet<>(keys.keySet()))); result.add("held_buttons", new Gson().toJsonTree(new TreeSet<>(buttons.keySet())));
        if (client.player != null) { result.addProperty("yaw", client.player.getYRot()); result.addProperty("pitch", client.player.getXRot());
            result.addProperty("player_x", client.player.getX()); result.addProperty("player_y", client.player.getY()); result.addProperty("player_z", client.player.getZ());
            result.addProperty("on_ground", client.player.onGround()); }
        return result;
    }
    private static JsonObject success(JsonObject request, JsonElement result) {
        var response = new JsonObject(); response.add("id", request.get("id")); response.addProperty("ok", true); response.add("result", result); return response;
    }
    private static CommandError fail(String code, String message) { return new CommandError(code, message); }
    private static String string(JsonObject r, String name) {
        if (!r.has(name) || !r.get(name).isJsonPrimitive() || !r.get(name).getAsJsonPrimitive().isString()) throw fail("INVALID_ARGUMENT", name + " must be a string");
        return r.get(name).getAsString();
    }
    private static double number(JsonObject r, String name) {
        if (!r.has(name) || !r.get(name).isJsonPrimitive() || !r.get(name).getAsJsonPrimitive().isNumber()) throw fail("INVALID_ARGUMENT", name + " must be a number");
        double value = r.get(name).getAsDouble();
        if (!Double.isFinite(value) || Math.abs(value) > 1000000) throw fail("INVALID_ARGUMENT", name + " is outside supported range");
        return value;
    }
    private static int integer(JsonObject r, String name) {
        double value = number(r, name);
        if (value != Math.rint(value)) throw fail("INVALID_ARGUMENT", name + " must be an integer");
        return (int) value;
    }
    private static int keyCode(String name) {
        String normalized = name.toUpperCase(Locale.ROOT).replace('-', '_');
        normalized = switch (normalized) { case "CTRL", "CONTROL" -> "LEFT_CONTROL"; case "SHIFT" -> "LEFT_SHIFT"; case "ALT" -> "LEFT_ALT"; case "ESC" -> "ESCAPE"; case "RETURN" -> "ENTER"; case "CMD", "SUPER" -> "LEFT_SUPER"; default -> normalized; };
        normalized = switch (normalized) {
            case "ENTER" -> "RETURN";
            case "LEFT_SHIFT" -> "LSHIFT";
            case "RIGHT_SHIFT" -> "RSHIFT";
            case "LEFT_CONTROL" -> "LCONTROL";
            case "RIGHT_CONTROL" -> "RCONTROL";
            case "LEFT_ALT" -> "LALT";
            case "RIGHT_ALT" -> "RALT";
            case "LEFT_SUPER" -> "LGUI";
            case "RIGHT_SUPER" -> "RGUI";
            case "PAGE_UP" -> "PAGEUP";
            case "PAGE_DOWN" -> "PAGEDOWN";
            case "LEFT_BRACKET" -> "LBRACKET";
            case "RIGHT_BRACKET" -> "RBRACKET";
            case "GRAVE_ACCENT" -> "GRAVE";
            case "CAPS_LOCK" -> "CAPSLOCK";
            case "SCROLL_LOCK" -> "SCROLLLOCK";
            case "NUM_LOCK" -> "NUMLOCK";
            case "PRINT_SCREEN" -> "PRINTSCREEN";
            case "KP_ENTER" -> "NUMPADENTER";
            case "KP_EQUAL" -> "NUMPADEQUALS";
            case "KP_ADD" -> "ADD";
            case "KP_MULTIPLY" -> "MULTIPLY";
            default -> normalized;
        };
        switch (normalized) {
            case "KP_DECIMAL": return org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_KP_PERIOD;
            case "KP_SUBTRACT": return org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_KP_MINUS;
            case "KP_DIVIDE": return org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_KP_DIVIDE;
            case "MENU": return org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_APPLICATION;
        }
        if (normalized.matches("KP_[0-9]")) normalized = "NUMPAD" + normalized.charAt(3);
        try {
            int code = InputConstants.class.getField("KEY_" + normalized).getInt(null);
            return code;
        } catch (ReflectiveOperationException e) { throw fail("UNKNOWN_KEY", "Unknown key: " + name); }
    }
}
