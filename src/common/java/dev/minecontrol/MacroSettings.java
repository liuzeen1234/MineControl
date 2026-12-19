package dev.minecontrol;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class MacroSettings {
    record Field(String id, String label, String type, JsonPrimitive initial,
                 int min, int max, List<String> choices) {
        JsonPrimitive validate(JsonElement value) {
            if (!(value instanceof JsonPrimitive primitive)) throw invalid(label);
            return switch (type) {
                case "integer" -> {
                    try {
                        int number = primitive.getAsBigDecimal().intValueExact();
                        if (!primitive.isNumber() || number < min || number > max) throw invalid(label);
                        yield new JsonPrimitive(number);
                    } catch (ArithmeticException | NumberFormatException e) { throw invalid(label); }
                }
                case "toggle" -> {
                    if (!primitive.isBoolean()) throw invalid(label);
                    yield primitive;
                }
                case "text", "choice" -> {
                    if (!primitive.isString() || primitive.getAsString().length() > 240
                            || (type.equals("choice") && !choices.contains(primitive.getAsString()))) throw invalid(label);
                    yield primitive;
                }
                default -> throw invalid(label);
            };
        }
    }

    record Page(String id, String title, String shortcut, String hudText, List<Field> fields) {
        static Page parse(JsonElement raw) {
            try {
                JsonObject json = raw.getAsJsonObject();
                String id = identifier(json, "id");
                String title = text(json, "title", 100, false);
                String shortcut = text(json, "shortcut", 3, false).toUpperCase(Locale.ROOT);
                if (!shortcut.matches("[A-Z0-9]|F(?:[1-9]|1[0-9]|2[0-4])")) throw invalid("shortcut");
                String hudText = json.has("hudText") ? text(json, "hudText", 100, true) : "";
                List<Field> fields = new ArrayList<>();
                Set<String> ids = new HashSet<>();
                for (JsonElement element : json.getAsJsonArray("fields")) {
                    JsonObject field = element.getAsJsonObject();
                    String fieldId = identifier(field, "id");
                    if (!ids.add(fieldId)) throw invalid("duplicate field " + fieldId);
                    String type = text(field, "type", 10, false);
                    List<String> choices = new ArrayList<>();
                    if (type.equals("choice")) {
                        for (JsonElement choice : field.getAsJsonArray("choices"))
                            choices.add(string(choice, "choice", 100, false));
                    }
                    int min = 0, max = 0;
                    if (type.equals("integer")) {
                        min = field.getAsJsonPrimitive("min").getAsBigDecimal().intValueExact();
                        max = field.getAsJsonPrimitive("max").getAsBigDecimal().intValueExact();
                    }
                    Field definition = new Field(fieldId, text(field, "label", 100, false),
                            type, field.getAsJsonPrimitive("initial"), min, max, List.copyOf(choices));
                    definition.validate(definition.initial());
                    fields.add(definition);
                }
                return new Page(id, title, shortcut, hudText, List.copyOf(fields));
            } catch (NullPointerException | ClassCastException | IllegalStateException | ArithmeticException e) {
                throw invalid("page definition");
            }
        }

        JsonObject values(JsonObject saved) {
            var result = new JsonObject();
            for (Field field : fields) {
                JsonElement value = saved == null ? null : saved.get(field.id());
                try { result.add(field.id(), field.validate(value)); }
                catch (IllegalArgumentException e) { result.add(field.id(), field.initial()); }
            }
            return result;
        }
    }

    record Registration(String instance, String file, String name, Page page) {}
    record HudLine(String text, boolean conflict, boolean inactive) {}

    static List<HudLine> hud(List<Registration> registrations, Set<String> reserved) {
        var counts = new HashMap<String, Integer>();
        for (Registration registration : registrations) counts.merge(registration.page().shortcut(), 1, Integer::sum);
        var taken = new HashSet<>(reserved);
        var lines = new ArrayList<HudLine>();
        for (Registration registration : registrations) {
            Page page = registration.page();
            boolean inactive = !taken.add(page.shortcut());
            boolean conflict = counts.get(page.shortcut()) > 1 || reserved.contains(page.shortcut());
            String label = page.shortcut() + (page.hudText().isBlank() ? "" : " " + page.hudText())
                    + "(" + registration.name().replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ") + ")";
            lines.add(new HudLine(label, conflict, inactive));
        }
        return lines;
    }

    private Path directory;

    void attach(Path path) { directory = path.resolve(".settings"); }

    private Path path(Registration registration) {
        if (directory == null) throw new IllegalStateException("Macro settings storage unavailable");
        return directory.resolve(registration.file()).resolve(registration.page().id() + ".json");
    }

    JsonObject read(Registration registration) throws IOException {
        Path path = path(registration);
        JsonObject saved = Files.exists(path) ? JsonParser.parseString(Files.readString(path)).getAsJsonObject() : null;
        return registration.page().values(saved);
    }

    void save(Registration registration, JsonObject draft) throws IOException {
        var values = new JsonObject();
        for (Field field : registration.page().fields())
            values.add(field.id(), field.validate(draft.get(field.id())));
        Path target = path(registration);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".settings-", ".tmp");
        try {
            Files.writeString(temp, values.toString());
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String identifier(JsonObject object, String field) {
        String id = text(object, field, 64, false);
        if (!id.matches("[a-zA-Z0-9_-]+")) throw invalid(field);
        return id;
    }

    private static String text(JsonObject object, String field, int max, boolean empty) {
        return string(object.get(field), field, max, empty);
    }

    private static String string(JsonElement element, String field, int max, boolean empty) {
        if (!(element instanceof JsonPrimitive primitive) || !primitive.isString()) throw invalid(field);
        String value = primitive.getAsString();
        if ((!empty && value.isBlank()) || value.length() > max || value.codePoints().anyMatch(c ->
                Character.isISOControl(c) || Character.getType(c) == Character.LINE_SEPARATOR
                        || Character.getType(c) == Character.PARAGRAPH_SEPARATOR)) throw invalid(field);
        return value;
    }

    private static IllegalArgumentException invalid(String field) {
        return new IllegalArgumentException("Invalid setting: " + field);
    }
}
