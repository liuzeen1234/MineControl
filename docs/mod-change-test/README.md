# 主 Mod 改动游戏内验证

日期：2026-12-29。范围为当前工作区未提交的主 Mod 改动；未测试或修改独立宏的自动钓鱼、村民刷新、挖矿等业务流程。

已实际启动包含当前代码的 Minecraft 26.2 和 26.3 开发客户端，在独立测试世界副本中完成以下验证，未发现需要修复的主 Mod 故障。本次只新增测试探针、驱动和记录，未修改主 Mod 功能代码。

## 环境与隔离

- macOS arm64，Java 25.0.3，Gradle 9.5.1，Loom 1.17.21。
- 26.2：Fabric Loader 0.19.3，Fabric API 0.161.0+26.2；`run-mod-change-26.2`，端口 25589。
- 26.3：Fabric Loader 0.19.5，Fabric API 0.161.0+26.3；`run-mod-change-26.3`，端口 25590。
- 各实例只使用 `saves/mod-change-test` 测试世界副本；原存档与其他已运行实例未操作。测试结束后关闭了本次启动的两个客户端。
- 测试探针是单独的 `build/test-mods/mod-change-test.jar`，通过实例 `mods` 目录加载，不进入正式 Mod。输入探针同样单独加载。辅助 Java 程序仅用于检测进程启动、停止与清理，非独立宏业务验收。

## 已通过的实际检查

| 主 Mod 功能 | 验证内容 |
| --- | --- |
| 按键续期 | `key.hold` 的 `renew: true` 保持按住至延长后的期限；未设置续期时拒绝重复按住；到期、reset 和物理 F9 均释放输入。 |
| 菜单快照 | 实际由集成服务端打开村民及箱子窗口；返回槽位、报价、状态号、自定义名称、Lore 和物品组件；检测角色允许读取但禁止点击。 |
| 菜单保护 | 过期状态号、错误标题、非法槽位、玩家背包槽位被拒绝；光标持物时对另一个非空槽位的点击被拒绝，关闭窗口后两个钻石均保留。 |
| 单次交易 | `menu.lock_select` / `menu.lock_take` 实际支付 3 绿宝石换 1 书架；报价 uses 从 0 到 1，村民经验从 0 到 1，光标为空；背包及交易支付槽合计绿宝石减少 3；旧 uses 拒绝重放；箱子窗口拒绝交易操作。 |
| 方块扫描 | 在已加载世界实际放置并扫描滴水石锥、紫珀块、末地烛、龙首和刷怪笼；专用扫描与默认扫描结果隔离；并发扫描返回 `SCAN_BUSY`；所属会话结束后可立即启动下一轮扫描。 |
| 钓鱼观察 | 真实鱼竿输入生成/收回鱼漂，`cast` 正确变化；在集成服务端显式设置同步的 `DATA_BITING` 标记，客户端 `observe.fishing.biting` 正确变为 true / false。此项验证同步和读取接口，不是自然咬钩或钓鱼宏成功率验收。 |
| F9 紧急停止 | 经原生键盘回调路径触发 F9，立即撤销待启动 token、清理会话与输入，并终止未注册的真实 Java 子进程；自动重启被禁止，手动 resume 后恢复。 |
| 启动失败 | 无效 Java 源码在真实子进程中编译失败后，进程及待注册会话均被清理。 |
| 世界生命周期 | 按键续期及未结束扫描期间断开世界，输入与会话释放；重新加载后可正常开始新的扫描。 |
| 本地聊天 | `chat.local` 显示本地消息，拒绝含控制字符的文本。 |

另外运行了独立的游戏内原生输入回归：26.2 **42 项通过**，26.3 **31 项通过**，包括物理输入屏蔽、模拟输入通行、F8、F9、停止键改绑、光标释放与恢复。26.2 探针另覆盖 `input.block` 的跨连接状态及与宏屏蔽的组合。

原始证据保存在本地的 `docs/mod-change-test/26.2/` 和 `26.3/`：`results*.json`、`input-capture.json`、`client-evidence.log`、`merchant-before.json`、`merchant-after.json` 和 `inventory-trade.json`。这些测试输出由 `.gitignore` 忽略，不随源码提交；测试方法和本页摘要保留在仓库中。绿宝石统计须包含菜单支付槽，不能仅比较玩家背包。

本地 `packaging.json` 保存产物 SHA-256 和打包检查结果：正式 jar 仅嵌入隐藏公共运行库，不包含宏入口或测试探针，并声明钓鱼 Accessor。`source-fingerprints.json` 保存实测时的源码指纹。这些生成文件同样不提交。

## 复现入口

测试工具位于 [`tools/mod-change-test`](../../tools/mod-change-test/)。先准备对应版本的独立实例，将测试世界副本放在 `run-mod-change-<版本>/saves/mod-change-test`，配置上述端口，确保英文界面及小渲染距离。不要使用自己的正常游戏存档。

```sh
# 以 26.2 为例，先构建探针，再手动放入独立实例。
./gradlew modChangeTestJar inputCaptureTestJar -I tools/mod-change-test/probe.init.gradle -Pmc=26.2 --offline
cp build/test-mods/mod-change-test.jar run-mod-change-26.2/mods/
cp build/test-mods/minecontrol-input-capture-test.jar run-mod-change-26.2/mods/
touch run-mod-change-26.2/config/mod-change-load.trigger
./gradlew runClient -Pmc=26.2 -PrunDir=run-mod-change-26.2 -x downloadAssets --offline
# 另一个终端运行接口检查；脚本会修改上面指定的测试世界。
python3 tools/mod-change-test/run.py --version 26.2 --port 25589
# 接口检查结束且世界已加载后，再触发原生输入探针。
touch run-mod-change-26.2/config/input-capture-test.trigger
```

26.3 将版本及端口分别替换为 `26.3` 和 `25590`。离线启动要求本机已有完整依赖及必要资源。不同版本的构建应串行进行，避免客户端加载时切换任务输出。报告中的检查数量可能因后续扩充而变化，应查看实际 `checks` 列表和状态。

边界：没有在本轮启动 1.20.1 / 1.20.4，也没有测试远程多人服务器、Xaero 路标兼容、自然钓鱼收益或所有容器/交易类型。本轮交易验证的是绿宝石换书架路径；不将其扩展为全部交易类型的实测结论。
