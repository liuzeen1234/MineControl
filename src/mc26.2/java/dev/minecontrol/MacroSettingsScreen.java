package dev.minecontrol;

import com.google.gson.*;
import java.io.IOException;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MacroSettingsScreen extends Screen {
    private final MacroCoordinator coordinator;
    private final MacroSettings.Registration registration;
    private final JsonObject draft;
    private int offset;
    private String error = "";

    MacroSettingsScreen(MacroCoordinator coordinator, MacroSettings.Registration registration) throws IOException {
        super(Component.literal(registration.page().title()));
        this.coordinator = coordinator;
        this.registration = registration;
        draft = coordinator.settingsValues(registration);
    }

    private List<MacroSettings.Field> fields() { return registration.page().fields(); }
    private int capacity() { return Math.max(1, (height - 88) / 26); }
    private int left() { return Math.max(8, width / 2 - 180); }
    private int controlWidth() { return Math.max(58, Math.min(170, width / 2 - 12)); }

    @Override protected void init() {
        offset = Math.min(offset, Math.max(0, fields().size() - capacity()));
        for (int i = offset; i < Math.min(fields().size(), offset + capacity()); i++) {
            MacroSettings.Field field = fields().get(i);
            int y = 35 + 26 * (i - offset);
            int x = width / 2 + 4;
            if (field.type().equals("toggle") || field.type().equals("choice")) {
                addRenderableWidget(Button.builder(Component.literal(label(field)), button -> {
                    JsonElement value = draft.get(field.id());
                    if (field.type().equals("toggle")) draft.addProperty(field.id(), !value.getAsBoolean());
                    else {
                        List<String> choices = field.choices();
                        draft.addProperty(field.id(), choices.get((choices.indexOf(value.getAsString()) + 1) % choices.size()));
                    }
                    error = "";
                    button.setMessage(Component.literal(label(field)));
                }).bounds(x, y, controlWidth(), 20).build());
            } else {
                EditBox input = new EditBox(font, x, y, controlWidth(), 20, Component.literal(field.label()));
                input.setMaxLength(field.type().equals("integer") ? 11 : 240);
                input.setValue(draft.get(field.id()).getAsString());
                input.setResponder(value -> {
                    error = "";
                    if (field.type().equals("text")) draft.addProperty(field.id(), value);
                    else {
                        try { draft.addProperty(field.id(), Integer.parseInt(value)); }
                        catch (NumberFormatException e) { draft.addProperty(field.id(), value); }
                    }
                });
                addRenderableWidget(input);
            }
        }
        addRenderableWidget(Button.builder(Component.literal("保存"), button -> save()).bounds(width / 2 - 74, height - 26, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("取消"), button -> dismiss()).bounds(width / 2 + 4, height - 26, 70, 20).build());
        if (offset > 0)
            addRenderableWidget(Button.builder(Component.literal("‹"), button -> move(-capacity())).bounds(left(), height - 26, 24, 20).build());
        if (offset + capacity() < fields().size())
            addRenderableWidget(Button.builder(Component.literal("›"), button -> move(capacity())).bounds(width - left() - 24, height - 26, 24, 20).build());
    }

    private String label(MacroSettings.Field field) {
        JsonElement value = draft.get(field.id());
        return field.type().equals("toggle") ? (value.getAsBoolean() ? "开启" : "关闭") : value.getAsString();
    }

    private void move(int step) {
        offset = Math.max(0, offset + step);
        rebuildWidgets();
    }

    private void save() {
        try {
            coordinator.saveSettings(registration, draft);
            dismiss();
        } catch (IllegalArgumentException e) {
            error = e.getMessage();
        } catch (IOException | IllegalStateException e) {
            error = "无法保存宏设置";
            MineControlClient.LOG.warn(error, e);
        }
    }

    @Override public void tick() {
        if (!coordinator.settingsActive(registration)) dismiss();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        for (int i = offset; i < Math.min(fields().size(), offset + capacity()); i++) {
            String label = font.plainSubstrByWidth(fields().get(i).label(), width / 2 - left() - 4);
            graphics.text(font, label, left(), 41 + 26 * (i - offset), 0xFFFFFFFF);
        }
        if (!error.isEmpty()) graphics.centeredText(font, Component.literal(error), width / 2, height - 42, 0xFFFF6262);
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { save(); }

    private void dismiss() { minecraft.gui.setScreen(null); }
}
