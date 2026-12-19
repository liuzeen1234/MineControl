package dev.minecontrol;

import com.google.gson.*;
import java.io.IOException;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

final class MacroSettingsScreen extends Screen {
    private final MacroCoordinator coordinator;
    private final MacroSettings.Registration registration;
    private final JsonObject draft;
    private int offset;
    private String error = "";

    MacroSettingsScreen(MacroCoordinator coordinator, MacroSettings.Registration registration) throws IOException {
        super(Text.literal(registration.page().title()));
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
                addDrawableChild(ButtonWidget.builder(Text.literal(label(field)), button -> {
                    JsonElement value = draft.get(field.id());
                    if (field.type().equals("toggle")) draft.addProperty(field.id(), !value.getAsBoolean());
                    else {
                        List<String> choices = field.choices();
                        draft.addProperty(field.id(), choices.get((choices.indexOf(value.getAsString()) + 1) % choices.size()));
                    }
                    error = "";
                    button.setMessage(Text.literal(label(field)));
                }).dimensions(x, y, controlWidth(), 20).build());
            } else {
                TextFieldWidget input = new TextFieldWidget(textRenderer, x, y, controlWidth(), 20, Text.literal(field.label()));
                input.setMaxLength(field.type().equals("integer") ? 11 : 240);
                input.setText(draft.get(field.id()).getAsString());
                input.setChangedListener(value -> {
                    error = "";
                    if (field.type().equals("text")) draft.addProperty(field.id(), value);
                    else {
                        try { draft.addProperty(field.id(), Integer.parseInt(value)); }
                        catch (NumberFormatException e) { draft.addProperty(field.id(), value); }
                    }
                });
                addDrawableChild(input);
            }
        }
        addDrawableChild(ButtonWidget.builder(Text.literal("保存"), button -> save()).dimensions(width / 2 - 74, height - 26, 70, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("取消"), button -> dismiss()).dimensions(width / 2 + 4, height - 26, 70, 20).build());
        if (offset > 0)
            addDrawableChild(ButtonWidget.builder(Text.literal("‹"), button -> move(-capacity())).dimensions(left(), height - 26, 24, 20).build());
        if (offset + capacity() < fields().size())
            addDrawableChild(ButtonWidget.builder(Text.literal("›"), button -> move(capacity())).dimensions(width - left() - 24, height - 26, 24, 20).build());
    }

    private String label(MacroSettings.Field field) {
        JsonElement value = draft.get(field.id());
        return field.type().equals("toggle") ? (value.getAsBoolean() ? "开启" : "关闭") : value.getAsString();
    }

    private void move(int step) {
        offset = Math.max(0, offset + step);
        clearAndInit();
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

    @Override public void render(DrawContext graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        graphics.drawCenteredTextWithShadow(textRenderer, title, width / 2, 12, 0xFFFFFFFF);
        for (int i = offset; i < Math.min(fields().size(), offset + capacity()); i++) {
            String label = textRenderer.trimToWidth(fields().get(i).label(), width / 2 - left() - 4);
            graphics.drawTextWithShadow(textRenderer, label, left(), 41 + 26 * (i - offset), 0xFFFFFFFF);
        }
        if (!error.isEmpty()) graphics.drawCenteredTextWithShadow(textRenderer, Text.literal(error), width / 2, height - 42, 0xFFFF6262);
    }

    @Override public boolean shouldPause() { return false; }
    @Override public void close() { save(); }

    private void dismiss() { client.setScreen(null); }
}
