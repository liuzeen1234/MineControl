package dev.minecontrol;

import com.google.gson.*;
import java.util.function.BiPredicate;

/** Reads only synchronized client sign text; never loads chunks or queries server NBT. */
public final class SignQuery {
    private SignQuery() {}
    @FunctionalInterface public interface Reader { JsonObject sign(int x, int y, int z); }
    public static RegionQuery.Range parse(JsonObject request) {
        if (!request.has("pos")) return RegionQuery.parse(request);
        if (request.has("from") || request.has("to"))
            throw new RegionQuery.Error("INVALID_ARGUMENT", "Use pos or from/to, not both");
        var box = new JsonObject(); box.add("from", request.get("pos")); box.add("to", request.get("pos"));
        return RegionQuery.parse(box);
    }
    public static JsonObject scan(RegionQuery.Range r, int minY, int maxYExclusive,
            BiPredicate<Integer,Integer> loaded, Reader reader, String dimension, long tick) {
        RegionQuery.validate(r, minY, maxYExclusive, loaded);
        var signs = new JsonArray();
        int size = 0;
        for (int y=r.y1(); y<=r.y2(); y++) for (int z=r.z1(); z<=r.z2(); z++) for (int x=r.x1(); x<=r.x2(); x++) {
            var entry = reader.sign(x,y,z);
            if (entry == null) continue;
            var pos = new JsonObject(); pos.addProperty("x",x); pos.addProperty("y",y); pos.addProperty("z",z);
            entry.add("pos",pos);
            size += entry.toString().length();
            if (size > 700000) throw new RegionQuery.Error("RESPONSE_TOO_LARGE", "Sign response too large; split the query");
            signs.add(entry);
        }
        var result = new JsonObject(); result.addProperty("source","client_snapshot");
        result.addProperty("dimension",dimension); result.addProperty("tick",tick);
        var gson = new Gson();
        result.add("from",gson.toJsonTree(new int[]{r.x1(),r.y1(),r.z1()}));
        result.add("to",gson.toJsonTree(new int[]{r.x2(),r.y2(),r.z2()}));
        result.addProperty("volume",r.volume()); result.addProperty("sign_count",signs.size()); result.add("signs",signs);
        try { return ObservationData.bounded(result); }
        catch (IllegalStateException e) { throw new RegionQuery.Error("RESPONSE_TOO_LARGE", "Sign response too large; split the query"); }
    }
}
