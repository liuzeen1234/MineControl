package dev.minecontrol.sdk;

import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;

/** A Minecraft-independent settings page rendered by MineControl. */
public record SettingsPage(String id, String title, String shortcut, String hudText, List<Field> fields) {
    public SettingsPage { fields = List.copyOf(fields); }

    public record Field(String id, String label, String type, JsonPrimitive initial,
                        int min, int max, List<String> choices) {}

    public static Builder builder(String id) { return new Builder(id); }

    public static final class Builder {
        private final String id;
        private String title, shortcut, hudText = "";
        private final List<Field> fields = new ArrayList<>();

        private Builder(String id) { this.id = id; }
        public Builder title(String value) { title = value; return this; }
        public Builder shortcut(String value) { shortcut = value; return this; }
        public Builder hudText(String value) { hudText = value; return this; }
        public Builder integer(String id, String label, int initial, int min, int max) {
            fields.add(new Field(id, label, "integer", new JsonPrimitive(initial), min, max, List.of()));
            return this;
        }
        public Builder toggle(String id, String label, boolean initial) {
            fields.add(new Field(id, label, "toggle", new JsonPrimitive(initial), 0, 0, List.of()));
            return this;
        }
        public Builder text(String id, String label, String initial) {
            fields.add(new Field(id, label, "text", new JsonPrimitive(initial), 0, 0, List.of()));
            return this;
        }
        public Builder choice(String id, String label, String initial, String... choices) {
            fields.add(new Field(id, label, "choice", new JsonPrimitive(initial), 0, 0, List.of(choices)));
            return this;
        }
        public SettingsPage build() { return new SettingsPage(id, title, shortcut, hudText, fields); }
    }
}
