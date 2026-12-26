package dev.minecontrol;

import com.google.gson.*;

public final class SignQueryTest {
    private static void require(boolean b) { if (!b) throw new AssertionError(); }
    private static void error(String code, Runnable action) {
        try { action.run(); throw new AssertionError(code); }
        catch (RegionQuery.Error e) { require(e.code.equals(code)); }
    }
    public static void run() {
        var point = SignQuery.parse(JsonParser.parseString("{\"pos\":[-1,64,0]}").getAsJsonObject());
        require(point.volume() == 1);
        var range = SignQuery.parse(JsonParser.parseString("{\"from\":[0,64,0],\"to\":[-1,64,0]}").getAsJsonObject());
        var result = SignQuery.scan(range, -64,320,(x,z)->true,(x,y,z)->x == 0 ? null :
            JsonParser.parseString("{\"id\":\"minecraft:oak_sign\",\"front\":[\"正面中文\",\"\",\"三\",\"四\"],\"back\":[\"背面\",\"2\",\"\",\"\"]}").getAsJsonObject(),"test",42);
        require(result.get("sign_count").getAsInt() == 1);
        var sign = result.getAsJsonArray("signs").get(0).getAsJsonObject();
        require(sign.getAsJsonObject("pos").get("x").getAsInt() == -1);
        require(sign.getAsJsonArray("front").get(0).getAsString().equals("正面中文"));
        require(sign.getAsJsonArray("back").get(0).getAsString().equals("背面"));
        require(sign.getAsJsonArray("back").size() == 4);
        require(SignQuery.scan(point,-64,320,(x,z)->true,(x,y,z)->null,"test",0).get("sign_count").getAsInt() == 0);
        error("CHUNK_NOT_LOADED",()->SignQuery.scan(range,-64,320,(x,z)->false,(x,y,z)->{throw new AssertionError();},"test",0));
        error("OUT_OF_HEIGHT",()->SignQuery.scan(point,65,320,(x,z)->true,(x,y,z)->null,"test",0));
        error("INVALID_ARGUMENT",()->SignQuery.parse(JsonParser.parseString("{\"pos\":[0,0,0],\"from\":[0,0,0]}").getAsJsonObject()));
        error("RESPONSE_TOO_LARGE",()->SignQuery.scan(point,-64,320,(x,z)->true,(x,y,z)->{var e=new JsonObject();e.addProperty("front","字".repeat(700001));return e;},"test",0));
        System.out.println("Sign point/region/front/back/limits checks passed");
    }
}
