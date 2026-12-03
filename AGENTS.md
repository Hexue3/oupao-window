# AGENTS.md — Oupao Window 开发约定

本仓库是 **Oupao Window**（ColorOS 16/17 小窗增强 LSPosed 模块）的源码。
任何 AI/助手在这个仓库改代码前，先完整读一遍本文件。

## 1. 能改什么

- 只改 `app/src/main/` 下的 `java/`、`kotlin/`、`res/`、`AndroidManifest.xml`、`resources/`。
- `app/build.gradle.kts` 只有在需要加依赖/改版本时才能动。
- **不要碰**：`build/`、`.gradle/`、`.kotlin/`、`local.properties`、`*.apk`、`.github/`（CI 配置）。

## 2. 同步流程（双端对等，强制）

电脑和手机都是 **平等的编辑端**，哪边方便就在哪边改。两端都以私有仓库
`Hexue3/oupao-window-sync` 为唯一同步点，**默认分支 `main` 已跟踪私有仓库**，
所以两端的命令完全一样：

```bash
git pull            # 开工第一件事：拉最新
# ...改代码...
git add -A
git commit -m "[电脑] 说明改了什么"   # 或 "[手机] ..."
git push            # 推到私有仓库
```

铁律：

1. **开工必 pull，收工必 commit**。换设备前一定先 commit（并让用户 push），
   否则另一端的 pull 拿不到你的改动。
   助手环境没有 git 凭据：**助手只 commit，push 由用户在本机 MGit 里点**，助手不要尝试 push。
2. commit message 前缀写 `[电脑]` 或 `[手机]`，方便看历史时知道改动来自哪端。
3. **遇到冲突不要硬 merge**：`git merge --abort` / `git rebase --abort` 后停手，
   把冲突文件列给用户决定。两端都是 AI 在改，自动合很容易把别人的改动冲掉。
4. 公开仓库 `Hexue3/oupao-window` 只在用户明确说“上传”时由电脑端手动推
   （`git push origin main`）。**任何时候都不要自动推公开仓库。**

## 3. 版本号与出包

- **每次改代码（手机、电脑都一样）都要把 `versionCode` 加 1**，并保持
  `versionName = "4.0-" + versionCode` 一致。纯文档改动（`*.md`）不加。
- 版本号是两端共用的同一行：**先 `git pull`，基于最新值 +1**，不要写死数字。
- 手机端一般没有 Android SDK：**改代码 + 加 1，不编译**。
- 电脑端出包：`gradlew.bat assembleRelease --offline`。
  **出包时不再额外加 1**，直接用当前的 `versionCode`
  （手机端或电脑端在改代码时已经加过了）。
- 产物命名 `dist\oupao-4.0-<versionCode>.apk`，出包后用 aapt2 校验 versionCode/versionName。

## 4. 代码约定

- 一个功能只保留一条实现路径；不要加多层兜底/多候选，除非明确是 C16/C17 跨版本兼容。
- 删除功能时，把对应的配置键、UI 入口、日志一起删干净。
- 高频路径不要逐帧拼字符串日志；用 `SLog.r(tag,msg,间隔)` 限流。
- 改完删掉临时调试探针和临时截图。
- 改 UI/布局前先看实际截图，不要凭猜测坐标。

### 4.1 新增开关必须接到「页面总开关」

设置页每个 `PageSpec` 可能带 `masterKey`（页面总开关）。**新增 RowSpec 时**：

1. 先确认它属于哪一页；该页有 `masterKey` → `Cfg` 里的访问器必须用该页的 gate，
   不允许用 `plainGate`：

   | 页面总开关 | 必须使用的 gate |
   |---|---|
   | `oupao_flyop_master`（Flyme小窗） | `flyopGate(key, def)` |
   | `oupao_fly_ui`（Flyme式UI） | `flyUiGate(key, def)` |
   | `oupao_sug_master`（Aicy建议） | `sugGate(key, def)` |
   | `oupao_game_master`（游戏模式） | `gameGate(key, def)` |
   | `oupao_fly_master`（Flyme菜单） | 自己用 `flyMaster()` 判（数值类） |
   | `oupao_idx_master`（字母引索） | `idxBool(...)` |

2. 页面**没有** `masterKey`（如「轻量打开」「消息提醒」）才允许 `plainGate`。
3. 确实不该受页面总开关约束的开关，登记到 `tools/check_page_gates.py` 的
   `WHITELIST` 并写明原因，不要静默放过。
4. 新增页面时，如果它有总开关，先在 `tools/check_page_gates.py` 的
   `GATE_OF_MASTER` 里登记映射。

**改完必须跑**（新增/修改的开关不能出现 WARN）：

```bash
python3 tools/check_page_gates.py
```

输出含义：`OK` 已接、`WARN` 没接或接错、`INFO` 无统一访问器（需人工确认消费端）、
`SKIP` 该页没有总开关。

## 5. 关键架构（改之前先定位）

| 位置 | 职责 |
|---|---|
| `kotlin/.../XInit.kt` → `Module.kt` → `Boot.kt` | 模块入口、按进程分发 hook |
| `kotlin/.../Cfg.kt` | 配置：prefs 为权威源，`/data/system/oupao_cfg` 文件兜底（newest-wins） |
| `java/.../Hooks.java` | WMS / caption / 通知等系统 hook |
| `java/.../FlyH.java` | 小窗启动、全屏→小窗过渡 |
| `java/.../ZoomGate.java` | 小窗数量上限（=1 时串行开窗/关旧窗） |
| `java/.../Sug.java` / `Bub.kt` | 通知气泡（旧建议气泡 / 合并气泡） |
| `java/.../FlyFanH.java` | 自绘扇形菜单 |
| `kotlin/.../CouiShell.kt` / `CouiUi.kt` / `Pages.kt` | 设置页（COUI / ColorOS 17 凝光视效） |
| `java/.../Sug.java` 的 `show()` | 所有气泡显示的收敛点 |

## 6. 测试与验收

- 装完包必须重启一次才生效。**完整重启与软重启交替使用**：一次 `adb reboot`、下一次软重启；
  **连续第二次软重启不会重载 dex**（静默失效，测到的还是旧包）。
  判断时先对比 `dumpsys package <pkg> | grep lastUpdateTime` 和本次开机时间，
  装包晚于开机就必须重启。
- 手机端改完只做静态检查（语法/引用），行为验证在电脑端出包后做。
- 用户会自己实测；AI 不要擅自把未验证的改动推到公开仓库。

## 7. 给 AI 的开场指令模板

> 先读仓库根目录的 `AGENTS.md`，按其中约定工作。
> 任务：<具体要改什么>。
> 流程：先 `git pull`，改完把 `versionCode` +1（`versionName` 同步），
> 然后 `git add -A && git commit -m "[手机] ..." && git push`。
> 不要动 `build/`/`.github/`，不要推公开仓库。
> 遇到冲突就停下来告诉我，不要自己 merge。
