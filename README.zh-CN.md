# MineControl

[English](README.md) | 简体中文

Minecraft Fabric 客户端控制 Mod，配套标准库 Python CLI `minectl`。支持 Minecraft **26.3 / 26.2 / 1.20.4 / 1.20.1**。26.2 和 26.3 使用 Java 25，1.20.x 使用 Java 17。

游戏内界面、设置和宏状态提示跟随 Minecraft 的语言设置，提供简体中文和英文；其他语言回退为英文。宏文件名和宏自身输出保持原样。见[语言切换测试记录](docs/localization/README.md)。

[Modrinth](https://modrinth.com/mod/minecontrol) · [问题反馈](https://github.com/liuzeen1234/MineControl/issues) · [协议文档](docs/PROTOCOL.md) · [Java SDK](java-sdk/README.md) · [更新日志](CHANGELOG.zh-CN.md)

## 各版本功能区别

四个 Minecraft 目标通过 `-Pmc` 构建参数选择，使用同一仓库维护。1.20.1 和 1.20.4 共用旧版适配代码，功能范围一致；26.2 是默认开发目标，具有更多专用查询和操作接口。

| 功能 | 1.20.1 / 1.20.4 | 26.2 / 26.3 |
| --- | --- | --- |
| CLI、本机 TCP、键鼠模拟、后台控制、GUI 操作 | 支持 | 支持 |
| JSON 宏：循环、条件、等待 | 支持 | 支持 |
| 玩家位置、背包、区域方块查询、NBT 观察 | 支持 | 支持，另有有效物品数据组件 |
| 外部 Java SDK 基础控制 | 支持 | 支持 |
| 宏身份注册、权限、通道广播和游戏内进程管理 | 支持 | 支持 |
| F8 宏管理、导入/删除文件、运行 Java 源码或 jar | 支持 | 支持 |
| 宏运行 HUD、可改键的 F9 全部停止 | 支持 | 支持 |
| 宏运行时屏蔽物理输入、释放/恢复系统光标、设置页 | 支持 | 支持 |
| 附近玩家查询、最近受伤记录、聊天命令专用接口 | 尚未接入 | 支持 |
| 容器读取、存入物品、关闭容器 | 尚未接入 | 支持 |
| 目标方块扫描、Xaero 路标接口 | 尚未接入 | 支持 |

Java SDK 共用不代表所有方法或独立宏都可跨版本运行；依赖上述专用接口的宏需要 26.2 或 26.3。四个版本均已接入游戏内宏进程管理。宏程序必须单独生成可执行 jar，由用户手动添加；主 Mod 只提供控制能力和隐藏公共运行库，不预装宏程序。

26.2 的宏管理、输入隔离、调度和方块检测有游戏内实测记录；旧版近期部分公共功能仅完成编译兼容检查，不代表所有能力均已实测。具体范围见 [测试记录](docs/TESTING.md)。

1.20.1 和 1.20.4 的游戏内宏功能补齐及实测见 [Issue #1 验收记录](docs/issue-1/README.md)。

## 安装

1. 使用匹配 Minecraft 版本的 Fabric Loader 和 Fabric API，最低 Loader 版本见下表。
2. 将对应游戏版本的 MineControl 普通 jar 放入客户端实例的 `mods`；无需服务端安装。源码构建产物位于 `build/libs/`，sources jar 用于阅读源码。
3. 启动游戏。配置首次自动写入实例的 `config/minecontrol.json`；日志出现 `MineControl listening on 127.0.0.1:25580` 表示就绪。
4. 安装 Python 3.9+，在此项目目录运行 `./minectl ping`。Windows 使用 `python cli/minectl.py ping`。

| Minecraft | 游戏 Java | 最低 Fabric Loader | 构建产物 |
| --- | --- | --- | --- |
| 26.3 | 25 | 0.19.5 | `minecontrol-mc26.3-1.1.0.jar` |
| 26.2 | 25 | 0.19.3 | `minecontrol-mc26.2-1.1.0.jar` |
| 1.20.4 | 17 | 0.15.11 | `minecontrol-mc1.20.4-1.1.0.jar` |
| 1.20.1 | 17 | 0.15.11 | `minecontrol-mc1.20.1-1.1.0.jar` |

发布文件的可用版本以下载页面为准；四个目标均可从源码分别构建。

CLI 无第三方 Python 依赖，可以单独复制 `cli/minectl.py` 使用。服务只接受本机回环连接；本机程序可操作游戏。服务并发接收连接，游戏操作在客户端线程按队列执行；空闲连接会超时退出。

## 用法

```sh
./minectl ping
./minectl status
./minectl ui list
./minectl ui click 4
./minectl ui set 9 on
./minectl ui type 6 '测试世界'
./minectl ui type 6 '追加内容' --mode append
./minectl key tap ESCAPE
./minectl key down LEFT_SHIFT
./minectl key down W
./minectl key up W
./minectl key up LEFT_SHIFT
./minectl key hold SPACE 10
./minectl mouse click left
./minectl mouse down right
./minectl mouse up right
./minectl mouse hold left 20
./minectl mouse goto 200 120
./minectl mouse move 30 -10
./minectl wait screen OptionsScreen --timeout-ms 10000
./minectl wait screen none
./minectl input reset
./minectl --port 25581 --timeout 20 status
```

控件 ID 从 0 开始，只有当前屏幕有效。每次改变屏幕后重新 `ui list`；可使用控件类名、标签、位置和 `value` 定位。`ui set` 支持 CheckboxWidget 和布尔值 CyclingButtonWidget，重复设置不会反复切换。其他控件用 `ui click`，无法枚举的自定义界面用坐标鼠标输入。禁用或隐藏控件和只读输入框不会被强制操作。文本的长度上限和过滤仍由 Minecraft 控件决定。

按键不区分大小写，使用 GLFW 名称，如 `W`、`SPACE`、`F3`、`LEFT_CONTROL`、`RIGHT_SHIFT`。别名包括 `CTRL`、`SHIFT`、`ALT`、`ESC`、`RETURN`、`CMD`。组合输入通过多个 down 再逐个 up 完成。键盘命令模拟按键事件；Unicode 文字通过 `ui type` 输入。

`tap`、`click` 的按下状态维持一个客户端 tick，下一 tick 开始时释放；回复表示已按下并安排释放。`hold` 的回复也在安排成功后返回。客户端通常每秒 20 tick。CLI 退出不会释放 down，up/reset、到期或退出世界会释放。重复 down/tap 同一个已经模拟按住的键返回 `INPUT_HELD`，避免意外破坏已有按住状态。

GUI 的 goto/move 使用 GUI 缩放后坐标，原点在左上角；status 返回尺寸和光标位置。无 GUI 时 move 使用原始鼠标增量单位，遵循普通鼠标灵敏度及反转 Y：每单位角度为 `0.15 × 8 × (0.6 × sensitivity + 0.2)^3` 度；默认灵敏度 0.5 时为 0.15°。视角直接更新，无平滑或电影镜头滤波；pitch 会被游戏限制。`mouse goto` 要求打开 GUI。

## 配置

```json
{
  "enabled": true,
  "port": 25580,
  "backgroundControl": true,
  "blockPhysicalInputDuringMacros": true,
  "maxHoldTicks": 1200,
  "requestTimeoutMs": 15000,
  "maxRequestBytes": 65536
}
```

四个版本均可在宏管理界面右上角点击“设置”，进入全屏设置页，切换“宏运行时屏蔽键鼠输入”；默认开启，立即生效并自动保存，点击“返回”或按 Esc 回到宏管理界面。关闭后可在宏运行时手动操作，停止快捷键始终有效。检测宏和调度宏单独运行时不屏蔽输入。其他配置修改后重启客户端。默认后台控制在游戏内允许失焦输入，并在本次会话禁用失焦暂停；正常关闭时恢复原失焦暂停值。`status.window_focused` 报告实际焦点。设为 false 使用原版焦点行为。世界菜单仍遵循原版暂停机制，客户端输入 tick 继续运行；先关闭暂停菜单再控制移动。`maxHoldTicks` 是所有 down 的最长客户端 tick 时长，也是 hold 上限。CLI 可设置 `MINECONTROL_PORT` 环境变量。

请求超时后先查看 status，再决定是否重试；已开始的游戏动作无法回滚。`wait screen` 超时必须小于服务的 requestTimeoutMs，默认 10 秒。退出世界和正常关闭客户端清理模拟输入。`input reset` 可随时释放本 Mod 保存的输入。

`./minectl input block on` 屏蔽物理键鼠，`./minectl input block off` 解除 API 屏蔽。TCP 请求为 `{"id":1,"command":"input.block","blocked":true}`，Java SDK 对应 `setPhysicalInputBlocked(boolean)`。返回的 `requestedBlocked` 表示 API 开关状态，`effectiveBlocked` 表示包含宏在内的实际屏蔽状态。屏蔽跨 TCP 连接保留，按停止宏快捷键（默认 F9）或退出世界会解除 API 屏蔽。

## 构建和验证

```sh
# 使用 Java 25 启动 Gradle；默认构建和测试 Minecraft 26.2。
./gradlew build
./gradlew build -Pmc=1.20.1
./gradlew runClient
python3 -m unittest discover -s tests -v
# 独立开发客户端停留在主菜单且没有已有世界时：
python3 tests/live_smoke.py
# 新建独立测试世界并进入后：
python3 tests/live_world.py
```

构建产物带 Minecraft 版本，四个版本可同时保存在 build/libs。开发客户端数据默认按版本隔离：26.3 / 26.2 使用 `run-26.3` / `run-26.2`，旧版使用 `run-1.20.4` 或 `run-1.20.1`；原 `run` 目录保留。可以用 `-PrunDir=目录` 指定其他测试目录。实际验证及限制见 [测试记录](docs/TESTING.md)，协议见 [协议文档](docs/PROTOCOL.md)。

26.2 原生输入隔离回归：`./gradlew inputCaptureTestJar` 生成 `build/test-mods/minecontrol-input-capture-test.jar`。仅将此测试探针放入隔离客户端的 mods，进入测试世界前创建该实例的 `config/input-capture-test.trigger` 文件。进入世界后自动验证原生键鼠/文字拦截、模拟输入通行、F9 停止、改键及恢复输入，结果写入 `config/input-capture-test-report.json`。探针不包含在正式 Mod 中。

## 多版本源码结构

Gradle 9.5.1 / Loom 1.17.21 需用 Java 25 启动；编译 1.20.x 时还需安装 JDK 17。
默认构建和开发测试目标为 **26.2**，`./gradlew build` 和 `./gradlew runClient` 均无需指定版本；旧版测试需显式指定 `-Pmc=1.20.4` 或 `-Pmc=1.20.1`。

```sh
./gradlew build -Pmc=26.3
./gradlew build -Pmc=26.2
./gradlew build -Pmc=1.20.4
./gradlew build -Pmc=1.20.1
```

26.2 / 26.3 使用官方无混淆类名，适配位于 `src/mc26.2/java` / `src/mc26.3/java`；26.3 复用未覆盖的 26.2 源码。旧版共用 `src/main/java`，另有 `src/mc1.20.1/java` 和 `src/mc1.20.4/java` 桥接代码。协议服务和配置在 `src/common/java` 共用。构建中间文件按版本隔离，可安装 jar 汇总到 `build/libs`。修改控制功能时须核对四个目标的适配和验证范围。
26.2 的 ui list 返回官方控件类名（如 EditBox、Checkbox、CycleButton），
wait screen 同样使用该版本的屏幕类名；CLI 命令与协议保持一致。

## Java 编程接口

在标题界面、暂停菜单或游戏中按 **F8** 打开宏列表。可选择、启动、停止 Java 宏，添加/删除 `.java`、可执行 `.jar` 文件，或打开宏文件夹。添加支持粘贴完整路径和拖入文件，同名自动改名；删除移入 `.trash` 回收站。文件位于当前游戏实例的 `config/minecontrol-programs/`，不预装宏程序，需通过“添加”手动导入独立宏 jar；支持多个检测宏、一个执行宏和一个调度宏并行；程序运行时声明身份，由管理器检查权限。启动后自动返回游戏。退出世界时停止检测宏、执行宏和 JSON 宏，保留调度宏；关闭客户端时停止全部宏。同一连接内跨维度加载期间保留宏，待世界就绪后继续。调度、命名通道广播及退出理由见 [宏调度说明](docs/MACRO-SCHEDULING.md)。运行库随 Mod 安装，源码可直接运行，无需另外打开终端。旧 JSON 宏仍通过 CLI 管理。

在四个支持版本中，注册的 Java 宏或 JSON 宏运行时，左上角显示当前宏和停止键，默认 **F9**，可在“控制 → 按键绑定 → 其他”修改。默认开启输入屏蔽：执行宏或 JSON 宏启动时清除手动按住状态，并将系统光标切换为可见、未捕获模式；不弹菜单、不暂停游戏。屏蔽期间禁止手动移动、点击、滚轮、文字输入及其他游戏快捷键；F8 仍可打开宏管理界面并手动操作，F9 通过原生按键回调和独立 GLFW 状态轮询保留监听。停止或完成后恢复手动操作与游戏鼠标捕获；若此时游戏失焦，等切回游戏后再恢复捕获，避免抢走桌面光标。宏通过 MineControl 接口注入的键鼠和 UI 操作继续生效。停止键被设为未绑定时仍保留 F9 作为备用键。仅检测宏或调度宏运行时保留手动操作。外部 Java 程序注册为执行宏后也纳入运行状态和输入屏蔽；未注册的普通程序不纳入。

系统光标切换参考 [Cursor-Toggle](https://github.com/liuzeen1234/Cursor-Toggle/blob/main/src/main/java/com/cursortoggle/CursorToggleClient.java) 的 GLFW cursor mode 实现；保留 Minecraft 内部逻辑捕获状态，以便宏自己的点击继续生效。

现在可以使用独立运行的 Java 17+ 程序，通过 SDK 方法控制角色，直接使用 Java 的变量、循环、函数和第三方库。接入、示例和方法列表见 [Java SDK 文档](java-sdk/README.md)。Mod 继续负责在客户端线程执行操作；现有 CLI 和 JSON 宏保持兼容。

```java
try (var mc = dev.minecontrol.sdk.MineControl.connect()) {
    mc.key().holdAndWait("w", 20);
    System.out.println(mc.position());
}
```

请先进入世界并选择可安全移动的位置。构建 SDK：`./gradlew :java-sdk:build`；只读连接检查：`./gradlew :java-sdk:smoke`。

## 宏脚本

JSON 宏在 Mod 内随客户端 tick 执行，CLI 返回后继续运行。JSON 宏每次只运行一个，并与 Java 执行宏互斥；Java 宏管理另支持多个检测宏、一个执行宏和一个调度宏并行。

```sh
./minectl macro run examples/macro-demo.json
./minectl macro status
./minectl macro stop
```

示例在世界内向前移动三次，每次按住 W 20 tick，再等待 25 tick；没有加载世界时退出循环。
宏文件是 JSON 数组，步骤支持：

- 指令：`{"command":"mouse.click","button":"left"}`，参数同协议。
- 等待：`{"wait":20}`，等待客户端 tick，范围 1–1000000。
- 循环：`{"repeat":10,"do":[...]}`，次数范围 0–1000000。
- 条件循环：`{"while":{"field":"world_loaded","value":true},"do":[...]}`。
- 分支：`{"if":{"field":"screen","value":null},"then":[...],"else":[...]}`，else 可省略。
- 跳出最近的循环：`{"break":true}`。

条件读取当前 `status` 的顶层字段，`op` 支持 `==`（默认）、`!=`、`<`、`<=`、`>`、`>=`；
大小比较只接受数字。无界面用 JSON `null` 判断；界面名使用 status 返回的完整类名。
未知字段会使宏报错。当前不支持变量、算术表达式或发送游戏聊天命令。手持物耐久和 NBT 条件见下方观察接口。

宏可调用现有键鼠、UI、ping、status 和 wait.screen 指令，不能调用宏管理或 input.reset。
`hold` 仅安排按住，不会等待释放；后续需用 wait 留出足够时间。
每 tick 最多执行一条内部指令，循环和分支也占 tick，实际运行时间会比 wait 总和更长。
wait.screen 遵循现有超时规则。

JSON 宏正常结束、停止、出错或退出世界时释放本 Mod 的所有模拟输入；同一服务器连接内跨维度传送时暂停执行，世界就绪后继续，加载期间不计等待 tick。
`input reset` 也会停止宏。结束前若仍有 hold，会被立即释放，应在脚本末尾等待其完成。
宏不会保存或自动恢复，重启后需重新运行。脚本最多 4096 条编译指令、嵌套 32 层，
上传请求仍受 maxRequestBytes（默认 65536 字节）限制。脚本结构在启动前检查，
具体指令参数在执行时检查；已有宏运行时再次启动会被拒绝。

## 手持物与准星目标观察

`./minectl observe` 导出主副手物品、准星方块状态以及方块实体/实体的客户端完整可序列化 NBT，无字段白名单。旧版提供物品 NBT，26.2 / 26.3 另提供有效数据组件（含默认值）。同时返回 JSON 与保留类型的 SNBT。

宏条件可用 `observe.main_hand.remaining_durability`、`observe.target.id` 等路径，支持路径数组、exists、all/any/not。原始数据位于 `nbt.data`，26.2 / 26.3 有效组件位于 `components.data`。完整字段与示例见 [协议文档](docs/PROTOCOL.md#客户端观察observe)。

这是客户端快照，不代表服务端完整 NBT；未同步数据无法取得。普通 status 保持轻量，完整观察通过 observe 按需读取。

## 玩家位置与区域地形

```sh
./minectl position
./minectl region -10 60 -10 10 70 10
./minectl region -10 60 -10 10 70 10 --text > terrain.txt
```

区域按两个角的绝对坐标查询，包含端点，输出兼容 AI Helper 的 MCBLUEPRINT v3 方块列表（方块 ID、全部状态属性，省略空气）。无需安装 AI Helper。单次最多 32768 格，只读客户端已加载区块；不会触发区块加载。区域暂不包含容器物品和告示牌文字。详见[协议](docs/PROTOCOL.md#玩家位置与区域方块查询)。

## 挖矿示例与测试工具

这些 Python 控制器需要准备好的生存环境、工具及材料，完整参数、保护条件和局限见 [挖矿控制器说明](docs/MINING.md)。

| 脚本 | 用途与边界 |
| --- | --- |
| `cli/mining_benchmark.py` | 安全双格矿道内的定时基准，记录背包变化、耐久和位移。 |
| `cli/straight_miner.py` | 仅依据准星可见方块开直线矿道，禁止区域查询。 |
| `cli/shaft_miner.py` | 双格交替下挖，确认落脚面后下降；不建造回程路线。 |
| `cli/fishbone_miner.py` | 固定鱼骨路线，允许矿道及新空腔外一格的受限查询。 |
| `cli/vein_miner.py` | 旧版已加载地形扫描与矿脉追踪，会读取隐藏方块，不适用于仅凭可见方块挖矿的要求。 |

保护条件不能保证任意洞穴都安全或掉落全部收集。计时可能在工作单元结束时检查，应以报告的实际时长为准；背包净增不等于挖掘方块数。仅在允许相应自动化和查询方式的环境中使用。

## 可选目标方块检测（26.2 / 26.3）

运行 `./gradlew build` 后，主 Mod 位于 `build/libs/`，独立宏位于 `build/macros/`：`block-detector.jar`（方块检测）和 `entity-click-program.jar`（实体延迟点击）。主 Mod 不再内置或自动释放这两个宏；原先已经添加的宏文件仍保留。

按 F8 →“添加”，选择 `block-detector.jar`，然后选中并启动，它以检测宏运行，保留手动操作，可与执行宏并行；F9 停止全部宏。

检测刷怪笼、末地传送门框架、铁门下半部分、铁栏杆、铁锁链、普通铁轨、强化深板岩、试炼宝库（普通及不祥宝库合并为一类）、紫水晶母岩（不含普通紫水晶块、晶芽及晶簇）、哭泣的黑曜石（不含普通黑曜石）和潮湿的海绵（不含普通海绵）。动力、探测、激活铁轨和试炼刷怪笼不在范围内。仅扫描客户端已加载区块，固定启动时周围的已加载区块，覆盖完整高度扫描一次，完成后自动退出并通过 `$system` 广播退出理由“检查完成”；未加载区块不会被强制加载，服务器未发送的隐藏方块无法检测。

刷怪笼保留每个不同坐标，不做距离去重；同一维度的同一坐标重复扫描不会重复记录。其他方块分别与同类已保存点计算三维直线距离，距离 ≤70 格跳过，>70 格新增。被跳过的方块不作为去重中心；记录点取首次扫描发现的位置。不同服务器／单人存档及维度分别去重，拆掉方块后保留历史记录。

记录位于游戏实例的 `config/minecontrol-programs/block-detections/<世界标识的 SHA-256>.json`，包含世界标识、维度、类型、XYZ 和发现时间。每批新增记录后原子保存，重启继续去重。同一记录目录只允许一个检测程序运行。

安装 Xaero 小地图后自动添加“检测·刷怪笼”等路标到当前实际世界的默认／当前路标集合，十一类使用固定颜色。已验证 Xaero Minimap 26.6.0（Minecraft 26.2），其他版本接口可能不同。路标失败不丢失记录，本次退出时不无限重试；下次手动调用时补建缺失路标，不重复添加。删除检测宏后可重新手动添加独立 jar。公共运行库仍隐藏在 `.runtime/sdk.jar`，不出现在宏列表。

旧版输入隔离回归：`./gradlew legacyTestJar -Pmc=1.20.1`（或 `1.20.4`），将 `build/test-mods/` 中对应版本探针放入隔离开发客户端，创建 `config/input-capture-test.trigger` 后进入测试世界。结果写入 `config/input-capture-test-report.json`。探针不进入正式 Mod。开发客户端加载期间不要并发构建不同 MC 目标，Gradle 可能清理上一目标的任务输出。

## MC 26.3 适配

使用 `./gradlew build -Pmc=26.3` 构建，`./gradlew runClient -Pmc=26.3` 启动独立的 `run-26.3` 测试实例。需要 Java 25、Fabric Loader 0.19.5+、Fabric API 0.161.0+26.3。产物为 `build/libs/minecontrol-mc26.3-1.1.0.jar`。26.3 的独立 SDL 输入适配位于 `src/mc26.3/java`，保留 CLI 按键名称和左右鼠标按钮语义；宏仍单独打包，由用户手动添加。`./gradlew inputCaptureTestJar -Pmc=26.3` 可构建该版本专用的输入隔离探针，触发文件和报告路径同前文。26.2 仍为默认目标。

26.3 的构建、菜单键鼠及 31 项世界内输入隔离回归已通过，具体范围见 [26.3 测试记录](docs/compatibility-26.3/README.md)。

## 读取告示牌正反面

`./minectl signs 100 64 200` 读取指定坐标；
`./minectl signs 100 64 200 110 70 210` 扫描包含端点的区间。
结果中每块告示牌的 `front`、`back` 分别保存正反面四行纯文本（包括空行）。
只读客户端已加载区块，单次最多 32768 格。详见 [协议](docs/PROTOCOL.md#告示牌查询signsquery)。

## 许可证

[MIT](LICENSE)。
