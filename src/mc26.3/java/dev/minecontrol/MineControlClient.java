package dev.minecontrol;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import com.mojang.blaze3d.platform.InputConstants;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import java.util.function.IntPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
public final class MineControlClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("minecontrol");
    private static Config settings = new Config();
    private static boolean settingsLoaded;
    private static Controller controller;
    private static LocalServer server;
    private static boolean background;
    private static boolean oldPause;
    private static JavaMacroManager javaMacros;
    private static KeyMapping stopMacro;
    private static KeyMapping openMacros;
    private static boolean apiInputBlocked;
    private static boolean inputWasCaptured;
    private static boolean restoreCursorWhenFocused;
    public static JavaMacroManager javaMacros() { return javaMacros; }
    public static boolean inputCaptured() {
        return apiInputBlocked || macroInputCaptured();
    }
    static void setApiInputBlocked(boolean blocked) {
        if (apiInputBlocked == blocked) return;
        apiInputBlocked = blocked;
        updateInputCapture();
    }
    private static boolean macroInputCaptured() {
        return settings.blockPhysicalInputDuringMacros && ((javaMacros != null && javaMacros.executing())
                || (controller != null && controller.macroRunning()));
    }
    public static boolean capturePhysicalInput(long window) {
        var client = Minecraft.getInstance();
        return inputCaptured() && window == client.getWindow().handle()
                && !(client.gui.screen() instanceof MacroScreen) && !(client.gui.screen() instanceof AddMacroScreen)
                && !(client.gui.screen() instanceof SettingsScreen)
                && !(client.gui.screen() instanceof MacroSettingsScreen);
    }
    public static boolean blockPhysicalInputDuringMacros() { return settings.blockPhysicalInputDuringMacros; }
    public static boolean settingsAvailable() { return settingsLoaded; }
    public static void setBlockPhysicalInputDuringMacros(boolean value) throws java.io.IOException {
        boolean previous = settings.blockPhysicalInputDuringMacros;
        settings.blockPhysicalInputDuringMacros = value;
        try {
            settings.save(FabricLoader.getInstance().getConfigDir().resolve("minecontrol.json"));
        } catch (java.io.IOException e) {
            settings.blockPhysicalInputDuringMacros = previous;
            throw e;
        }
        updateInputCapture();
    }
    public static void updateInputCapture() {
        boolean captured = inputCaptured();
        var client = Minecraft.getInstance();
        if (captured != inputWasCaptured) {
            inputWasCaptured = captured;
            KeyMapping.releaseAll();
            ((MouseCaptureAccess) client.mouseHandler).minecontrol$clearInputState();
            if (captured) restoreCursorWhenFocused = false;
            else restoreCursorWhenFocused = client.level != null && client.gui.screen() == null
                    && client.mouseHandler.isMouseGrabbed();
        }
        if (captured) {
            releaseSystemCursor();
        } else if (restoreCursorWhenFocused) {
            if (client.level == null || client.gui.screen() != null || !client.mouseHandler.isMouseGrabbed()) {
                restoreCursorWhenFocused = false;
            } else if (client.getWindow().isFocused()) {
                client.mouseHandler.setIgnoreFirstMove();
                org.lwjgl.sdl.SDLMouse.SDL_SetWindowRelativeMouseMode(client.getWindow().handle(), true);
                restoreCursorWhenFocused = false;
            }
        }
    }
    /** Release the OS pointer without clearing Minecraft's logical grab required by macro clicks. */
    public static void releaseSystemCursor() {
        if (!inputCaptured()) return;
        long window = Minecraft.getInstance().getWindow().handle();
        org.lwjgl.sdl.SDLMouse.SDL_SetWindowRelativeMouseMode(window, false);
        org.lwjgl.sdl.SDLMouse.SDL_ShowCursor();
    }
    static void pollStopShortcut(IntPredicate rawKeyboardDown, IntPredicate rawMouseDown) {
        if ((!inputCaptured() && (javaMacros == null || !javaMacros.active()) && (controller == null || !controller.coordinator().active())) || stopMacro == null) return;
        var key = stopMacro.isUnbound() ? InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_F9)
                : KeyMappingHelper.getBoundKeyOf(stopMacro);
        boolean pressed = key.getType() == InputConstants.Type.KEYBOARD ? rawKeyboardDown.test(key.getValue())
                : key.getType() == InputConstants.Type.MOUSE && rawMouseDown.test(key.getValue());
        if (pressed) stopRunningMacros();
    }
    private static void pollStopShortcut() {
        long window = Minecraft.getInstance().getWindow().handle();
        if (!Minecraft.getInstance().getWindow().isFocused()) return;
        // Do not use InputConstants.isKeyDown: it intentionally hides physical keys from macros.
        pollStopShortcut(key -> {
                    var state = org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardState();
                    return state != null && key >= 0 && key < state.limit() && state.get(key) != 0;
                }, button -> (org.lwjgl.sdl.SDLMouse.SDL_GetMouseState((java.nio.FloatBuffer) null, null) & (1 << (button - 1))) != 0);
    }
    public static void handleStopKey(KeyEvent event) {
        if (stopMacro != null && (stopMacro.matches(event)
                || (stopMacro.isUnbound() && event.key() == InputConstants.KEY_F9))) stopRunningMacros();
    }
    private static java.util.Set<String> previousSettingsConflicts = java.util.Set.of();

    private static String settingsKey(String name) {
        String prefix = "key.keyboard.";
        return name.startsWith(prefix) ? name.substring(prefix.length()).toUpperCase(java.util.Locale.ROOT) : "";
    }

    private static java.util.Set<String> reservedSettingsKeys() {
        var keys = new java.util.HashSet<String>();
        if (stopMacro != null) keys.add(stopMacro.isUnbound() ? "F9" : settingsKey(KeyMappingHelper.getBoundKeyOf(stopMacro).getName()));
        if (openMacros != null) keys.add(settingsKey(KeyMappingHelper.getBoundKeyOf(openMacros).getName()));
        return keys;
    }

    public static boolean handleMacroSettingsKey(long window, int key) {
        var client = Minecraft.getInstance();
        if (controller == null || client.level == null || client.gui.screen() != null
                || window != client.getWindow().handle()) return false;
        String shortcut = settingsKey(InputConstants.Type.KEYBOARD.getOrCreate(key).getName());
        if (shortcut.isEmpty() || reservedSettingsKeys().contains(shortcut)) return false;
        var coordinator = controller.coordinator();
        for (var entry : coordinator.settingsPages()) {
            if (!entry.page().shortcut().equals(shortcut)) continue;
            Runnable open = () -> {
                if (client.gui.screen() != null || client.level == null || !coordinator.settingsActive(entry)) return;
                try { client.gui.setScreen(new MacroSettingsScreen(coordinator, entry)); }
                catch (java.io.IOException | RuntimeException e) { LOG.warn("无法打开宏设置页", e); }
            };
            if (client.isSameThread()) open.run();
            else client.execute(open);
            return true;
        }
        return false;
    }

    static java.util.List<MacroSettings.HudLine> macroSettingsHud() {
        return controller == null ? java.util.List.of()
                : MacroSettings.hud(controller.coordinator().settingsPages(), reservedSettingsKeys());
    }

    private static void notifySettingsConflicts() {
        var client = Minecraft.getInstance();
        var current = new java.util.LinkedHashSet<String>();
        if (client.level != null) {
            for (var row : macroSettingsHud()) {
                if (!row.conflict()) continue;
                current.add(row.text());
                if (previousSettingsConflicts.contains(row.text())) continue;
                String message = "宏设置快捷键冲突：" + row.text() + (row.inactive() ? "(失效)" : "");
                client.gui.chatListener().handleSystemMessage(net.minecraft.network.chat.Component.literal(message), false);
            }
        }
        previousSettingsConflicts = current;
    }

    public static boolean handleOpenMacrosKey(KeyEvent event) {
        if (openMacros != null && openMacros.matches(event)) {
            var client = Minecraft.getInstance();
            client.gui.setScreen(new MacroScreen(client.gui.screen()));
            return true;
        }
        return false;
    }
    public static boolean isMacroShortcutMenuOpen() {
        var screen = Minecraft.getInstance().gui.screen();
        return screen instanceof TitleScreen || screen instanceof PauseScreen;
    }
    public static void handleStopMouse(MouseButtonEvent event) {
        if (stopMacro != null && stopMacro.matchesMouse(event)) stopRunningMacros();
    }
    public static void stopRunningMacros() {
        stopRunningMacros(UiText.get("minecontrol.stop.reason"));
    }
    private static void stopRunningMacros(String reason) {
        boolean wasApiBlocked = apiInputBlocked;
        setApiInputBlocked(false);
        if (wasApiBlocked && !macroActive()) return;
        if (controller != null) controller.coordinator().emergency(reason);
        else if (javaMacros != null) javaMacros.stop();
    }
    public static String stopKeyLabel() {
        return stopMacro == null || stopMacro.isUnbound() ? "F9" : stopMacro.getTranslatedKeyMessage().getString();
    }
    private static void drawMacroSettingsHud(GuiGraphicsExtractor graphics) {
        var client = Minecraft.getInstance();
        if (client.level == null) return;
        int right = client.getWindow().getGuiScaledWidth() - 8;
        int maxWidth = Math.max(0, right - 8);
        int bottom = client.getWindow().getGuiScaledHeight() - 5;
        int y = 7;
        for (var row : macroSettingsHud()) {
            if (y + 11 > bottom) break;
            String suffix = row.inactive() ? "(失效)" : "";
            String line = client.font.plainSubstrByWidth(row.text(), Math.max(0, maxWidth - client.font.width(suffix))) + suffix;
            int x = right - client.font.width(line);
            graphics.fill(x - 3, y - 2, right + 3, y + 10, 0xDD142230);
            graphics.text(client.font, line, x, y, row.conflict() ? 0xFFFF6262 : 0xFFFFFFFF);
            y += 13;
        }
    }

    private static boolean macroActive() {
        return (javaMacros != null && javaMacros.active())
                || (controller != null && (controller.coordinator().active() || controller.macroRunning()));
    }

    public static void drawMacroStatus(GuiGraphicsExtractor graphics) {
        boolean macroActive = macroActive();
        if (!apiInputBlocked && !macroActive) return;
        var client = Minecraft.getInstance();
        String name = javaMacros != null && javaMacros.active() ? UiText.status(javaMacros.state())
                : controller != null && controller.coordinator().active() ? UiText.status(controller.coordinator().summary())
                : UiText.get("minecontrol.hud.json");
        int maxWidth = Math.max(80, client.getWindow().getGuiScaledWidth() - 24);
        String apiStatus = UiText.get(macroInputCaptured() ? "minecontrol.hud.blocked_both" : "minecontrol.hud.blocked_api");
        String running = client.font.plainSubstrByWidth(macroActive ? UiText.get("minecontrol.hud.running") + name : apiStatus, maxWidth);
        String hintText = apiInputBlocked
                ? UiText.get(macroActive ? "minecontrol.hud.stop_and_unblock" : "minecontrol.hud.unblock") + stopKeyLabel()
                : UiText.get("minecontrol.hud.stop") + stopKeyLabel()
                        + UiText.get(inputCaptured() ? "minecontrol.hud.blocked" : "minecontrol.hud.allowed");
        String hint = client.font.plainSubstrByWidth(apiInputBlocked && macroActive ? apiStatus : hintText, maxWidth);
        int panelWidth = Math.max(client.font.width(running), client.font.width(hint)) + 12;
        var lines = new java.util.ArrayList<String>();
        if (apiInputBlocked && macroActive) lines.add(hintText);
        if (controller != null) lines.addAll(controller.coordinator().hudLines());
        int maxLines = Math.max(0, (client.getWindow().getGuiScaledHeight() - 41) / 13);
        var visibleLines = lines.stream().limit(maxLines).map(line -> client.font.plainSubstrByWidth(line, maxWidth)).toList();
        for (String line : visibleLines) panelWidth = Math.max(panelWidth, client.font.width(line) + 12);
        int bottom = 36 + 13 * visibleLines.size();
        graphics.fill(5, 5, 5 + panelWidth, bottom, 0xDD142230);
        graphics.fill(5, 5, 7, bottom, 0xFF73DBA1);
        graphics.text(client.font, running, 12, 10, 0xFFB5F5CF);
        graphics.text(client.font, hint, 12, 23, 0xFFFFFFFF);
        int y = 36;
        for (String line : visibleLines) {
            graphics.text(client.font, line, 12, y, 0xFFFFFFFF);
            y += 13;
        }
    }
    public static boolean backgroundEnabled() { return background; }
    public static boolean isHeld(long window, int key) {
        return controller != null && controller.isHeld(window, key);
    }
    @Override public void onInitializeClient() {
        UiText.setResolver(net.minecraft.client.resources.language.I18n::get);
        stopMacro = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.minecontrol.stop_macro", InputConstants.KEY_F9, KeyMapping.Category.MISC));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("minecontrol", "running_macro"),
                (graphics, delta) -> { drawMacroStatus(graphics); drawMacroSettingsHud(graphics); });
        openMacros = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.minecontrol.macros", InputConstants.KEY_F8, KeyMapping.Category.MISC));
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            try {
                Config config = Config.load(FabricLoader.getInstance().getConfigDir().resolve("minecontrol.json"));
                settings = config;
                settingsLoaded = true;
                if (!config.enabled) return;
                controller = new Controller(client, config);
                server = new LocalServer(config, controller);
                server.start();
                javaMacros = new JavaMacroManager(FabricLoader.getInstance().getConfigDir()
                        .resolve("minecontrol-programs"), config.port, () -> {
                    var request = new JsonObject();
                    request.addProperty("id", "java-macro-cleanup");
                    request.addProperty("command", "input.reset");
                    if (controller != null) controller.submit(request);
                }, line -> LOG.info("[Java 宏] {}", line));
                javaMacros.coordinator(controller.coordinator());
                oldPause = client.options.pauseOnLostFocus;
                background = config.backgroundControl;
                if (background) client.options.pauseOnLostFocus = false;
                LOG.info("MineControl listening on 127.0.0.1:{}", config.port);
            } catch (Exception e) {
                LOG.error("Cannot start MineControl; check config and port", e);
                if (server != null) server.close();
                controller = null;
            }
        });
        // A dimension transfer replaces ClientLevel without ending the server session.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            client.execute(() -> setApiInputBlocked(false));
            if (controller != null) controller.worldExited();
        });
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            pollStopShortcut();
            if (controller != null) controller.tick();
            notifySettingsConflicts();
            while (stopMacro.consumeClick()) { /* Native callbacks and raw polling handle physical stop presses. */ }
            while (openMacros.consumeClick()) {
                if (!(client.gui.screen() instanceof MacroScreen))
                    client.gui.setScreen(new MacroScreen(client.gui.screen()));
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (controller != null) controller.coordinator().emergency("客户端退出");
            if (javaMacros != null) javaMacros.close();
            if (server != null) server.close();
            if (controller != null) controller.stop();
            if (background) client.options.pauseOnLostFocus = oldPause;
            background = false;
            controller = null;
            inputWasCaptured = false;
            restoreCursorWhenFocused = false;
        });
    }
}
