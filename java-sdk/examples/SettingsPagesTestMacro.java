import dev.minecontrol.sdk.MineControl;
import dev.minecontrol.sdk.SettingsPage;
import java.nio.file.Path;

public final class SettingsPagesTestMacro {
    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 25580 : Integer.parseInt(args[0]);
        Path jar = Path.of(SettingsPagesTestMacro.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String name = jar.getFileName().toString().replaceFirst("\\.jar$", "");
        try (var control = MineControl.connect(port, MineControl.MacroRole.DETECTION, name)) {
            var mining = control.registerSettingsPage(SettingsPage.builder("mining")
                    .title("挖矿设置 · " + name).shortcut("F6").hudText("挖矿")
                    .integer("distance", "挖掘距离", 64, 1, 512)
                    .toggle("collect", "收集掉落物", true).build());
            control.registerSettingsPage(SettingsPage.builder("storage")
                    .title("收纳设置 · " + name).shortcut("F6").hudText("收纳")
                    .choice("mode", "收纳方式", "自动", "自动", "手动").build());
            control.registerSettingsPage(SettingsPage.builder("notes")
                    .title("备注设置 · " + name).shortcut("F7")
                    .text("note", "备注", "").build());
            System.out.println("设置页已注册，挖掘距离：" + mining.values().getInt("distance"));
            while (!control.stopRequested()) Thread.sleep(200);
        }
    }
}
