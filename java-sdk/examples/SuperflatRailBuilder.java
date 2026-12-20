import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecontrol.sdk.MineControl;
import dev.minecontrol.sdk.SettingsPage;
import dev.minecontrol.sdk.Snapshots.BlockPos;
import dev.minecontrol.sdk.Snapshots.Position;
import dev.minecontrol.sdk.Snapshots.Slot;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/** Lays an axis-aligned route using materials from the player's inventory. */
public final class SuperflatRailBuilder {
    private static final String POWERED = "minecraft:powered_rail";
    private static final String RAIL = "minecraft:rail";
    private static final String LEVER = "minecraft:lever";
    private static final int LEVER_INTERVAL = 17;
    private static final int POWER_RANGE = 8;

    record Direction(int x, int z) {
        static Direction towards(BlockPos from, BlockPos to) {
            return new Direction(Integer.compare(to.x(), from.x()), Integer.compare(to.z(), from.z()));
        }

        BlockPos step(BlockPos pos) {
            return offset(pos, x, 0, z);
        }

        BlockPos right(BlockPos pos) {
            return offset(pos, -z, 0, x);
        }

        String name() {
            if (x != 0) return x > 0 ? "east" : "west";
            return z > 0 ? "south" : "north";
        }
    }

    record Tile(BlockPos pos, BlockPos lever, String curve) {
        String rail() { return curve == null ? POWERED : RAIL; }
    }

    private final MineControl mc;
    private final String dimension;
    private double yawScale;
    private double pitchScale;

    private SuperflatRailBuilder(MineControl mc, String dimension) {
        this.mc = mc;
        this.dimension = dimension;
    }

    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 25580 : Integer.parseInt(args[0]);
        try (var mc = MineControl.connect(port, MineControl.MacroRole.EXECUTION, "超平坦铺轨")) {
            String confirm = "go_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            var page = mc.registerSettingsPage(SettingsPage.builder("route")
                    .title("超平坦铺轨").shortcut("F6").hudText("铺轨设置")
                    .text("end", "终点轨道格 X Z", "")
                    .choice("axis", "优先方向", "X", "X", "Z")
                    .choice("single", "单格路线的朝向", "东", "东", "西", "南", "北")
                    .toggle(confirm, "保存后开工", false).build());
            mc.setHudText("按 F6 填终点 X Z，保存开工时从当前位置起铺");
            while (!mc.stopRequested()) {
                var values = page.values();
                if (values.getBoolean(confirm) && mc.observe().active()) {
                    try {
                        var position = mc.position();
                        var start = position.block();
                        if (Math.abs(position.y() - start.y()) > .1 || !Boolean.TRUE.equals(mc.status().onGround()))
                            throw new IllegalArgumentException("请先站在完整方块顶面");
                        var end = endpoint(values.getString("end"), start.y());
                        var route = plan(start, end, values.getString("axis").equals("X"), values.getString("single"));
                        new SuperflatRailBuilder(mc, position.dimension()).build(route);
                        mc.exitReason("铺轨完成，共 " + route.size() + " 格");
                        return;
                    } catch (Exception failure) {
                        String reason = "铺轨停止：" + failure.getMessage();
                        mc.exitReason(reason.substring(0, Math.min(500, reason.length())));
                        throw failure;
                    }
                }
                Thread.sleep(250);
            }
        }
    }

    static BlockPos endpoint(String value, int y) {
        String[] parts = value.trim().split("[,，\\s]+");
        // Older settings saved X Y Z. Preserve the saved X and Z and use the current height.
        if (parts.length == 2 || parts.length == 3) {
            try {
                int x = Integer.parseInt(parts[0]);
                int z = Integer.parseInt(parts[parts.length - 1]);
                if (parts.length == 3) Integer.parseInt(parts[1]);
                if (Math.abs((long) x) < 29999999 && Math.abs((long) z) < 29999999)
                    return new BlockPos(x, y, z);
            } catch (NumberFormatException ignored) {
                // Report the expected coordinate format below.
            }
        }
        throw new IllegalArgumentException("请输入终点的两个整数坐标 X Z，例如 100 100");
    }

    private static BlockPos offset(BlockPos pos, int x, int y, int z) {
        return new BlockPos(pos.x() + x, pos.y() + y, pos.z() + z);
    }

    static List<Tile> plan(BlockPos start, BlockPos end, boolean xFirst, String single) {
        if (start.y() != end.y()) throw new IllegalArgumentException("起终点 Y 必须相同");
        int dx = Math.abs(end.x() - start.x());
        int dz = Math.abs(end.z() - start.z());
        if (dx + dz > 100_000) throw new IllegalArgumentException("单次路线最多铺设 100001 格");
        var route = new ArrayList<Tile>();
        if (start.equals(end)) {
            var direction = switch (single) {
                case "西" -> new Direction(-1, 0);
                case "南" -> new Direction(0, 1);
                case "北" -> new Direction(0, -1);
                default -> new Direction(1, 0);
            };
            route.add(new Tile(start, direction.right(start), null));
        } else if (dx == 0 || dz == 0) {
            appendStraight(route, start, Direction.towards(start, end), dx + dz + 1, false);
        } else {
            var corner = xFirst ? new BlockPos(end.x(), start.y(), start.z())
                    : new BlockPos(start.x(), start.y(), end.z());
            var incoming = Direction.towards(start, corner);
            var outgoing = Direction.towards(corner, end);
            appendStraight(route, start, incoming, xFirst ? dx : dz, false);
            var back = new Direction(-incoming.x(), -incoming.z());
            String ns = (back.z() != 0 ? back : outgoing).name();
            String ew = (back.x() != 0 ? back : outgoing).name();
            route.add(new Tile(corner, null, ns + "_" + ew));
            appendStraight(route, outgoing.step(corner), outgoing, xFirst ? dz : dx, true);
        }
        return route;
    }

    private static void appendStraight(List<Tile> route, BlockPos start, Direction direction,
                                       int count, boolean afterCurve) {
        int lastLever = 0;
        var pos = start;
        for (int index = 0; index < count; index++) {
            boolean power = index == 0 || (afterCurve ? index % LEVER_INTERVAL == 0
                    : (index + 1) % LEVER_INTERVAL == 0)
                    || (index == count - 1 && index - lastLever > POWER_RANGE);
            route.add(new Tile(pos, power ? direction.right(pos) : null, null));
            if (power) lastLever = index;
            pos = direction.step(pos);
        }
    }

    private void build(List<Tile> route) throws Exception {
        calibrate();
        for (int i = 0; i < route.size(); i++) {
            var tile = route.get(i);
            mc.setHudText("铺设 " + (i + 1) + "/" + route.size() + "  " + location(tile.pos()));
            requireGround(tile.pos());
            place(tile.pos(), tile.rail());
            if (tile.lever() != null) {
                requireGround(tile.lever());
                place(tile.lever(), LEVER);
                enableLever(tile.lever());
                if (!property(block(tile.pos(), false), "powered", "true"))
                    throw at("拉杆开启后动力铁轨未充能", tile.pos());
            }
            if (i > 0 && route.get(i - 1).curve() != null) {
                var corner = route.get(i - 1);
                if (!property(block(corner.pos(), false), "shape", corner.curve()))
                    throw at("转弯铁轨未连接成预期方向", corner.pos());
            }
            if (i > 0) walkTo(tile.pos());
        }
    }

    private void calibrate() throws Exception {
        var before = position();
        mc.mouse().move(10, 10);
        mc.waitTicks(1);
        var after = position();
        yawScale = angle(after.yaw() - before.yaw()) / 10;
        // If pitch was near a limit, measure a full step in the unclamped direction.
        if (Math.abs(after.pitch()) >= 89) {
            before = after;
            mc.mouse().move(0, -10);
            mc.waitTicks(1);
            after = position();
            if (after.pitch() == before.pitch()) {
                mc.mouse().move(0, 10);
                mc.waitTicks(1);
                after = position();
                pitchScale = (after.pitch() - before.pitch()) / 10;
            } else {
                pitchScale = (after.pitch() - before.pitch()) / -10;
            }
        } else {
            pitchScale = (after.pitch() - before.pitch()) / 10;
        }
        if (Math.abs(yawScale) < .00001 || Math.abs(pitchScale) < .00001)
            throw new IllegalStateException("无法校准视角");
    }

    private Position position() throws Exception {
        var observation = mc.observe();
        if (!observation.active() || observation.player() == null || !observation.player().alive()
                || !dimension.equals(observation.dimension()))
            throw new IllegalStateException("角色、维度或游戏界面已变化");
        return mc.position();
    }

    private static double angle(double degrees) {
        return ((degrees % 360) + 540) % 360 - 180;
    }

    private void aim(BlockPos pos, double height) throws Exception {
        for (int i = 0; i < 4; i++) {
            var p = position();
            double dx = pos.x() + .5 - p.x();
            double dz = pos.z() + .5 - p.z();
            double yaw = Math.toDegrees(Math.atan2(-dx, dz));
            double pitch = Math.toDegrees(Math.atan2(p.y() + 1.62 - pos.y() - height, Math.hypot(dx, dz)));
            double dyaw = angle(yaw - p.yaw());
            double dpitch = pitch - p.pitch();
            if (Math.abs(dyaw) < .4 && Math.abs(dpitch) < .4) return;
            mc.mouse().move(dyaw / yawScale, dpitch / pitchScale);
            mc.waitTicks(1);
        }
    }

    private static String location(BlockPos pos) {
        return pos.x() + " " + pos.y() + " " + pos.z();
    }

    private static IllegalStateException at(String message, BlockPos pos) {
        return new IllegalStateException(message + " @ " + location(pos));
    }

    private String block(BlockPos pos, boolean metadata) throws Exception {
        var request = new JsonObject();
        var coords = new JsonArray();
        coords.add(pos.x());
        coords.add(pos.y());
        coords.add(pos.z());
        request.add("from", coords);
        request.add("to", coords);
        if (metadata) request.addProperty("mining_metadata", true);
        String blueprint = mc.call("region.query", request).getAsJsonObject().get("blueprint").getAsString();
        String prefix = pos.x() + "," + pos.y() + "," + pos.z() + " ";
        return blueprint.lines().filter(line -> line.startsWith(prefix))
                .map(line -> line.substring(prefix.length()).trim()).findFirst().orElse("");
    }

    private static boolean property(String state, String name, String value) {
        return List.of(state.split("\\s+")).contains(name + "=" + value);
    }

    private static String id(String state) {
        return state.split("\\s+", 2)[0];
    }

    private void requireGround(BlockPos pos) throws Exception {
        String floor = block(offset(pos, 0, -1, 0), true);
        if (!property(floor, "_mc_top_full", "true") || !property(floor, "_mc_container", "false")
                || !block(offset(pos, 0, 1, 0), false).isEmpty())
            throw at("铺设位置需要完整地面和上方净空", pos);
    }

    private void select(String item) throws Exception {
        var slots = mc.inventory().slots();
        int hotbar = slots.stream().filter(s -> s.slot() >= 0 && s.slot() < 9 && has(s, item))
                .mapToInt(Slot::slot).findFirst().orElse(-1);
        if (hotbar < 0) {
            int source = slots.stream().filter(s -> s.slot() >= 9 && s.slot() < 36 && has(s, item))
                    .mapToInt(Slot::slot).findFirst()
                    .orElseThrow(() -> new IllegalStateException("背包缺少 " + item));
            hotbar = IntStream.range(0, 9)
                    .filter(index -> slots.stream().noneMatch(s -> s.slot() == index))
                    .findFirst()
                    .orElse(8);
            var swap = new JsonObject();
            swap.addProperty("item", item);
            swap.addProperty("slot", source);
            swap.addProperty("hotbar", hotbar);
            mc.call("inventory.swap_hotbar", swap);
        }
        mc.key().tap(Integer.toString(hotbar + 1));
        mc.waitTicks(2);
        var hand = mc.observe().mainHand();
        if (hand == null || hand.count() <= 0 || !item.equals(hand.id()))
            throw new IllegalStateException("未能选中 " + item + "，请检查快捷栏按键绑定");
    }

    private static boolean has(Slot slot, String item) {
        return slot.stack() != null && slot.stack().count() > 0 && item.equals(slot.stack().id());
    }

    private void place(BlockPos pos, String item) throws Exception {
        String existing = block(pos, false);
        String existingId = id(existing);
        if (existingId.equals(item)) return;
        switch (existingId) {
            case "" -> {}
            case "minecraft:brown_mushroom", "minecraft:red_mushroom" -> clearMushroom(pos, existingId);
            default -> throw at("铺设位置已有方块", pos);
        }
        select(item);
        var floor = offset(pos, 0, -1, 0);
        aim(floor, 1);
        var target = mc.observe().target();
        if (target == null || !floor.equals(target.pos()) || !"up".equals(target.face()))
            throw at("无法瞄准地面顶面", pos);
        click();
        awaitBlock(pos, item, null);
    }

    private void clearMushroom(BlockPos pos, String mushroom) throws Exception {
        aim(pos, .13);
        var target = mc.observe().target();
        if (target == null || !"block".equals(target.kind()) || !pos.equals(target.pos())
                || !mushroom.equals(target.id()))
            throw at("无法确认挡路的蘑菇", pos);
        mc.mouse().click(MineControl.MouseButton.LEFT);
        for (int i = 0; i < 12; i++) {
            String state = block(pos, false);
            if (state.isEmpty()) return;
            if (!mushroom.equals(id(state))) throw at("铺设位置已有方块", pos);
            mc.waitTicks(1);
        }
        throw at("未确认蘑菇已清除", pos);
    }

    private void enableLever(BlockPos pos) throws Exception {
        String state = block(pos, false);
        if (!property(state, "face", "floor")) throw at("需要落地拉杆", pos);
        if (property(state, "powered", "true")) return;
        aim(pos, .15);
        var target = mc.observe().target();
        if (target == null || !pos.equals(target.pos()) || !LEVER.equals(target.id()))
            throw at("无法瞄准拉杆", pos);
        click();
        awaitBlock(pos, LEVER, "powered");
    }

    private void click() throws Exception {
        position();
        mc.mouse().click(MineControl.MouseButton.RIGHT);
        mc.waitTicks(2);
    }

    private void awaitBlock(BlockPos pos, String item, String enabled) throws Exception {
        for (int attempt = 0; attempt < 12; attempt++) {
            String state = block(pos, false);
            if (id(state).equals(item) && (enabled == null || property(state, enabled, "true"))) return;
            mc.waitTicks(1);
        }
        throw at("未确认放置或开启 " + item, pos);
    }

    private void walkTo(BlockPos pos) throws Exception {
        for (int attempt = 0; attempt < 24; attempt++) {
            var p = position();
            if (Math.abs(p.y() - pos.y()) > .25) throw at("行走高度变化", pos);
            double dx = pos.x() + .5 - p.x();
            double dz = pos.z() + .5 - p.z();
            double distance = Math.hypot(dx, dz);
            if (distance < .26 && pos.equals(p.block())) return;
            double yaw = Math.toDegrees(Math.atan2(-dx, dz));
            mc.mouse().move(angle(yaw - p.yaw()) / yawScale, 0);
            mc.key().holdAndWait("w", distance > .6 ? 2 : 1);
            mc.key().up("w");
        }
        throw at("未能走到轨道格，请检查障碍及 W 键绑定", pos);
    }
}
