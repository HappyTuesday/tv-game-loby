# 游戏大厅

## 产品背景

游戏大厅是给孩子玩的电视小游戏集合，先适配小米电视，通过单个 APK 在目标电视上离线安装和游玩。孩子用原装遥控器从大厅选游戏、游玩、暂停和返回。当前包含九款游戏，每款都有对应产品文档（见「游戏目录」）。手柄列表、摇杆轴值、设备信息和按键日志从大厅右上角的「遥控器与设备」打开。

## 产品名称、图标和说明

- 当前产品名为「游戏大厅」。系统应用名、大厅标题和电视横幅统一使用该名称。
- 工程名为 `GameLobby`。交付给电视安装的 APK 命名为 `game-lobby-<版本号>.apk`，版本取自 `versionName`。
- 产品说明为「给孩子玩的电视小游戏。用遥控器选游戏，按确定键就能玩。」
- 图标采用深蓝圆角底、薄荷绿方向键和黄色星星。系统图标是 `app/src/main/res/drawable/app_icon.xml`，电视横幅是 `app/src/main/res/drawable-xhdpi/tv_banner.png`（320 × 180 px），沿用同一图标并带产品名称。更新品牌时同步检查这两项资源、`app_name` 和大厅文案。

## 工程与构建

- Android 原生 Java 工程，界面使用标准 Android View，代码以 Java 8 语言级别编译。当前没有第三方运行时依赖、原生库或应用权限声明，可完全离线运行。
- 单模块 `:app`，应用 ID 和 Java 命名空间均为 `tv.gamelobby.android`。Gradle Wrapper 8.13、Android Gradle Plugin 8.12.0、`compileSdk 35`、`targetSdk 34`、`minSdk 21`。使用 JDK 17 或 21、Android SDK Platform 35 和 Build Tools 35.0.0。
- `app/src/main/AndroidManifest.xml` 声明横屏，并保留 `LEANBACK_LAUNCHER` 和 `LAUNCHER` 入口。触摸屏为可选设备能力。
- 大厅与导航：`MainActivity` 管理页面导航、通用暂停、应用生命周期和确定键处理；`LobbyView` 根据 `GameCatalog` 渲染双栏大厅；`GameUsage` 记录各游戏启动次数并排序；`RemoteDiagnostics` 记录最近按键和设备信息。
- 每款游戏按「纯 Java 规则 / 状态类 + `GameSession` + 可选自绘 View」分层，规则类可在 JVM 上测试：

| 游戏 | 规则 / 状态 | 会话、输入与音频 | 绘制 |
| --- | --- | --- | --- |
| 记忆翻牌 | `MemoryBoard` | `MemoryGame` | 原生 View |
| 遥控迷宫 | `MazeBoard` | `MazeGame`、`MazeTimes`、`MazeSounds` | `MazeView`（4K `SurfaceView`） |
| 双人竞速迷宫 | `MazeRace` | `MazeRaceGame` | `MazeView`（共用） |
| 星海战机 | `StarWorld` | `StarFighterGame`、`StarScores`、`StarSounds` | `StarFighterView`、`StarRenderer` |
| 新霓虹俄罗斯方块 | `TetrisBoard` | `TetrisGame`、`TetrisScores`、`TetrisSounds` | `TetrisView`、`TetrisRenderer` |
| 拼图乐园 | `PuzzleBoard` | `PuzzleGame`、`PuzzleRecords`、`PuzzleSounds`、`PuzzleCatalog` | `PuzzleView`、`PuzzleRenderer` |
| 贪吃蛇乐园 | `SnakeBoard` | `SnakeGame`、`SnakeScores`、`SnakeSounds` | `SnakeView`、`SnakeRenderer` |
| 小熊赛车 | `BearRacerBoard` | `BearRacerGame`、`BearRacerScores`、`BearRacerProgress`、`BearRacerSounds` | `BearRacerView`、`BearRacerRenderer` |
| 2048 星球 | `Merge2048Board` | `Merge2048Game`、`Merge2048Scores`、`Merge2048Sounds` | `Merge2048View`、`Merge2048Renderer` |

- 运行 `./gradlew :app:assembleDebug :app:lintDebug`，在 `app/build/outputs/apk/debug/` 获取调试签名 APK。0.1.2 更换应用 ID，会作为独立应用安装；后续需要覆盖安装时，沿用应用 ID 和签名，并递增 `versionCode`。

### 本地 JDK 与构建命令

- 必须使用 JDK 17 或 21。系统默认的 Java 26 不能用于本项目：Gradle 8.13 的 Groovy/ASM 不识别 Java 26 class 文件版本 70，会在加载 `build.gradle` 时直接报 `Unsupported class file major version 70`。这不是工程代码或 Android SDK 的问题，不要为此改 `sourceCompatibility`。
- 本机已安装的 IDE 自带 JBR 可直接使用，不需要额外安装 JDK：
  - `/Applications/IntelliJ IDEA CE.app/Contents/jbr/Contents/Home` = JBR 21（本项目推荐）
  - `/Applications/PyCharm.app/Contents/jbr/Contents/Home` = JBR 17（备用）
- 在终端构建前设置 `JAVA_HOME` 和 `ANDROID_HOME`，不要把 IDE 路径写死进 `gradle.properties` 或提交到仓库：

```sh
export JAVA_HOME="/Applications/IntelliJ IDEA CE.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
"$JAVA_HOME/bin/java" -version
./gradlew :app:assembleDebug :app:lintDebug
```

- 如果换了电脑或 IDE 路径不同，用 `ls /Applications/*/Contents/jbr/Contents/Home` 查找，确认 `java -version` 为 17 或 21 后再运行 Gradle。`local.properties` 只写 `sdk.dir`，不要记录个人 JDK 路径。
- 规则测试同样使用该项目 JDK，按游戏分别编译。以贪吃蛇为例：

```sh
rm -rf /tmp/snake-check
"$JAVA_HOME/bin/javac" -d /tmp/snake-check \
  app/src/main/java/tv/gamelobby/android/MazeBoard.java \
  app/src/main/java/tv/gamelobby/android/SnakeBoard.java tools/SnakeBoardCheck.java
"$JAVA_HOME/bin/java" -cp /tmp/snake-check tv.gamelobby.android.SnakeBoardCheck
```

俄罗斯方块和拼图把类名换成 `TetrisBoard` / `PuzzleBoard` 及对应的 `tools/*Check.java`，方法相同；2048 星球还额外提供榜单排序检查，命令见 `README.md`。

## 技术栈选型

当前优先级是保证同一个 APK 可在小米电视上离线安装和游玩。大厅继续使用 Android 原生 Views，游戏目录、局内逻辑与大厅导航已拆开。首次引入 Kotlin 时优先用于独立游戏规则；需要更复杂的大厅布局或焦点交互时，优先评估 Compose for TV，可逐屏接入现有 View 工程。需要持续绘制的轻量 2D 玩法用 Android Canvas 和 `SurfaceView`，不引入运行库依赖。新依赖需核对 `minSdk` 并在目标电视上验证焦点移动和返回行为。[Android Kotlin 指南](https://developer.android.com/kotlin/first) · [Compose for TV 指南](https://developer.android.com/training/tv/playback/compose) · [Compose 与 View 互操作](https://developer.android.com/develop/ui/compose/migrate/interoperability-apis/compose-in-views)

| 方案 | 何时值得采用 | 目标电视需要验证 |
| --- | --- | --- |
| Kotlin + Compose for TV，局内按需使用 Canvas | 回合制、益智、轻量 2D，继续使用原生电视入口和按键处理 | 默认焦点、焦点恢复、设备上的流畅度和依赖所需 API。[Compose for TV 指南](https://developer.android.com/training/tv/playback/compose) |
| TypeScript + WebView | 有可复用的 HTML5 游戏，或确定要同时面向浏览器 | 实机 WebView 版本、离线资源、按键映射、音频和 Canvas 或 WebGL 渲染。[Android WebView 指南](https://developer.android.com/develop/ui/views/layout/webapps/webview) |
| Godot 4 + GDScript | 玩法需要场景编辑器、碰撞或大量精灵动画时，优先试做一个 2D 关卡 | 用包含 `armeabi-v7a` 的 APK 验证安装和遥控器，实测 Compatibility 渲染器所需的 OpenGL ES 3.0、帧时间和内存。[Godot 系统要求](https://docs.godotengine.org/en/stable/about/system_requirements.html) |
| Unity 6 + C# | 明确需要复杂 3D，或已有 Unity 项目和素材可以复用 | Unity 提供 ARMv7 和 Android TV 相关选项。真机需验证启动时间、内存、图形驱动和 D-pad 操作。[Unity Android Player 设置](https://docs.unity.com/en-us/engine/6000.0/manual/platform-specific/android/getting-started/class-player-settings) |

目前的真机结果只覆盖现有原生实现。引入新渲染方案时，先用代表性玩法在 MiTV-ASTRO 上验证冷启动、按键响应和暂停恢复，并记录实际帧时间和内存占用。

## 设备与验证基线

- **小米电视 MiTV-ASTRO。** Android 14（API 34），系统构建 `UD2A.240505.001.W1.OS4.0.1.0.USTAATV`，显示模式 3840 × 2160 @ 60 Hz，应用布局区域 1920 × 1080 px、320 dpi（约 960 × 540 dp）。界面用 dp 布局，在该应用区域验证文字和焦点框，不按 4K 屏幕像素硬编码。
- **ABI。** 真机上报 `armeabi-v7a`、`armeabi`；现有 Java APK 无需分包。引入 JNI 或包含 `.so` 的依赖时，APK 必须包含 `armeabi-v7a`。
- **按键。** 真机已捕捉 `KEYCODE_DPAD_CENTER`（23）和 `KEYCODE_DPAD_RIGHT`（22）的按下与松开。诊断面板 `DOWN` 为按下、`UP` 为松开，`r=` 表示重复次数，毫秒数为按住时长。
- **模拟器。** Android TV 14 模拟器已验证安装、电视启动入口、四方向键、`DPAD_CENTER`、`ENTER`、`NUMPAD_ENTER`、确定键长按、暂停恢复焦点、回大厅和重新开始。普通路径用 1920 × 1080、320 dpi；4K 路径用 3840 × 2160 显示配 1920 × 1080 应用区域。
- **实测记录。** 每款游戏的规则检查、显示尺寸、帧率、内存、模拟器流程和遗留问题记在对应产品文档的「实施与验证记录」。现有真机记录只覆盖 0.1.0 的安装与启动；新版桌面名称、图标、横幅、返回键、方向键长按和各游戏完整流程仍需在 MiTV-ASTRO 上复验。
- U 盘安装步骤见 [README](README.md)，未知来源授权由电视系统按安装来源处理。

## 电视画面清晰度约束

- **布局按 dp，绘图按实际像素。** 大厅、文字、信息栏和遥控器焦点沿用系统布局。新增或修改自绘游戏时，读取当前显示模式的物理尺寸和整屏逻辑尺寸，据此计算游戏区域占用的物理像素。布局尺寸、棋盘格数与绘图分辨率分别处理。
- **4K 显示、1080p 界面时按目标分辨率绘制。** 游戏区域使用 3840 × 2160 物理缓冲区，文字、线条和矢量图形在最终缓冲区坐标下栅格化，禁止把低分辨率整帧或精灵缓存放大。迷宫、星海战机、俄罗斯方块、拼图乐园、贪吃蛇乐园、小熊赛车和 2048 星球的现有实现均遵循此规则，细节见各自产品文档。
- **低频后处理层可低分辨率计算。** Bloom、光晕等只含低频信息的叠加层，允许在低分辨率离屏缓冲中计算，再按最终缓冲区尺寸叠加；3D 主画面、HUD、文字、线条和角色轮廓仍须在最终缓冲区直接栅格化。该叠加层创建失败时直接跳过，不得影响主画面或可玩性。
- **保留普通绘制路径。** 原生 1080p 电视以及逻辑尺寸已匹配物理尺寸的设备按布局像素绘制。高清绘图不可用时回退普通 View，回退后仍要能完整游玩，并保留方向键、长按、暂停和焦点恢复。
- **两种显示配置都要核验。** 分别验证 4K 显示配 1080p 界面、原生 1080p 显示，记录显示模式、游戏区域布局尺寸和实际缓冲区尺寸；后两项可在「遥控器与设备」查看。清晰度变更还要在 MiTV-ASTRO 上观察边缘、轮廓和 HUD。
- **静态内容可缓存，动态内容不放大。** 静态背景可按最终缓冲区尺寸预渲染并缓存，动态角色、弹道、粒子和 HUD 仍逐帧在最终缓冲区坐标绘制。4K 缓存要计入内存预算；暂停不释放，离开游戏时释放。

## 游戏设计要求

以下要求适用于所有新游戏和现有游戏的大改版，设计评审与验收逐条核对；与「电视画面清晰度约束」重复的部分以更严格者为准。

- **4K 画面。** 以 4K 为验收分辨率：4K 显示配 1080p 界面时，游戏区域使用 3840 × 2160 物理缓冲区直接绘制，文字、线条和矢量图形在最终缓冲区坐标下栅格化，禁止把低分辨率整帧或精灵缓存放大。普通 1080p 显示按布局像素绘制，API 26 以下或 Surface 失败时回退普通 View，回退后仍要能完整游玩。画面要有统一的视觉风格、清晰的层次和可读的 HUD，不能只靠堆叠特效。
- **动作手感。** 以 60 Hz 为目标，移动、旋转、跳跃、碰撞等关键动作要有加速与减速、缓动、预备与收尾，配合形变、拖尾、粒子、震屏、命中停顿等反馈，做到丝滑且有质感；不能出现瞬移、抖动、明显输入延迟或帧率骤降。逻辑用固定步长推进，每个显示帧限制补步次数，低帧率下不穿透碰撞。4K 路径必须实测帧时间和 jank，不能只验证 1080p。
- **趣味性与难度。** 每局要有明确目标、即时反馈、风险与回报的选择，以及随局数、时间或波次变化的新机制，避免用重复操作拉长时长。开局 1 分钟内应让玩家理解目标和操作，中后期通过新敌人、新机关、提速或限制资源形成难度曲线；失败要能让玩家说清原因并有重试动力。难度在目标电视上实测调整，不能只堆数值；至少提供一种可选的更高难度或挑战目标。
- **音效与音乐。** 操作、命中、成功、失败、状态变化和结算都要有可辨识的音效，并有一段可无缝循环的背景音乐；音效与动作同步，音量平衡，不爆音、不叠播。暂停、Home 和离开游戏时停止音效与音乐，恢复后从暂停点继续；离开游戏时释放音频资源。素材可使用原创合成、自制录音或外部授权资源，来源和许可要可追溯。
- **结算与排行榜。** 每局结束必须显示本机排行榜（至少前 10 名）和本局成绩；当前这局所在行用醒目底色和「本局」标记高亮，未进入前 10 时按真实名次追加显示。榜单跨进程持久化，排序规则稳定，同分用次级指标排序，同一 runId 只记录一次。必须提供「清空榜单」入口：二次确认、默认选中「取消」、只删除本游戏的排行键；清空后显示空榜、最高分重置，并在 Activity 重建后保持为空。
- **游戏手柄。** 遥控器仍是第一输入，全部流程可用方向键、确定键和返回键完成；同时必须支持手柄：左摇杆和十字键移动，A 作为确定与主操作，B 作为返回与暂停，X、Y、肩键和触发器按玩法分配。摇杆要有死区和连续输入，手柄热插拔、断开重连、双手柄同时连接不能串键或卡死。暂停、结算和 Activity 重建后要清空持续按键状态，确认动作只在松开时触发一次。
- **素材、模型与依赖。** 允许使用外部素材、现成模型、自建模型和自制素材，也允许引入成熟的三方库、游戏引擎或框架，但必须：确认许可允许分发并记录来源；离线可用，不新增网络权限；APK 包含 `armeabi-v7a` 原生库；在 MiTV-ASTRO 上验证冷启动、帧时间、内存、音频、焦点和返回行为；不破坏现有遥控器导航和暂停恢复。引入引擎或大型库前，先用代表性玩法做最小验证，再决定是否全面接入。
- **专业标准。** 规则、状态与渲染分离，规则类可在 JVM 上测试；帧循环、暂停、恢复和 Activity 重建可重复调用且不丢状态；输入按下与松开成对处理；音频、位图和 Surface 有明确的生命周期与释放路径。代码沿用现有包结构和命名，提交前运行 `./gradlew :app:assembleDebug :app:lintDebug`，完成模拟器和真机回归，并把实测帧率、内存、显示尺寸和遗留问题记入对应游戏文档的「实施与验证记录」；代码完成后按「变更纪律」完成独立 code review，评审通过才能提交。

## 产品文档

- **每个游戏一份产品文档。** 文档放在 `docs/games/`，文件名使用 `GameCatalog` 中的稳定游戏 ID（如 `memory-match.md`、`star-fighter.md`）。一个游戏 ID 对应一份文档；单人「遥控迷宫」和双人「双人竞速迷宫」是两个游戏，分别维护。文档用中文书写，面向设计评审与验收，不替代本文件的工程约束和 README 的玩家说明。
- **文档结构。** 至少包含：概述与目标（目标玩家、单局时长、核心体验、成功标准）；功能与玩法规则（目标、胜负、计分、难度曲线、随机与重开、边界情况）；操作（遥控器和手柄的完整映射、菜单与暂停焦点路径、确认在松开时触发）；界面与反馈（标题、游玩、暂停、结算的画面构成、HUD、动画、4K 与 1080p 绘制要求）；音频（音效清单、背景音乐、暂停与离开行为）；结算与排行榜（展示字段、排序规则、当前行高亮、未进榜处理、清空流程与持久化键）；持久化与恢复（保存内容、Activity 重建和进程被杀后的行为）；非目标与限制；验收清单；实施与验证记录；变更记录。
- **先文档后实现。** 新游戏先落产品文档并确认设计，再写规则和界面代码；文档未定稿不进入实现。修改现有游戏时先更新对应产品文档，写明改动原因、预期行为和影响范围，再改代码。
- **同步维护。** 产品文档与代码、测试在同一次变更中提交；行为与文档不一致时先对齐文档再改实现，不能只改代码不更新文档。发布前核对操作映射、排行榜规则、清空与恢复行为是否与实现一致。
- **存量状态。** 现有九款游戏均已有对应产品文档；后续新增游戏和改动继续按本流程维护，文档与实现不一致时视为待修复问题。

## 新增游戏时

- 新游戏先满足「游戏设计要求」，在 `docs/games/<游戏 ID>.md` 落产品文档并确认设计，再按以下步骤接入大厅。
- 建立独立的游戏规则类和 `GameSession` 实现。在 `GameCatalog.GAMES` 注册稳定的游戏 ID、名称与说明的字符串资源、封面资源和创建方法。参考 `MemoryGame::new`，大厅会自动生成对应的介绍和游戏卡片，无需改 Activity。
- `GameSession.view()` 返回局内根视图。`resume()` 恢复默认或上次的控件焦点并启动所需计时，`pause()` 停止计时、动画和持续按键状态。`saveState()` 用 `Bundle` 保存能恢复牌局的最小状态，创建方法接受该状态。实时玩法可通过 `onKeyEvent()` 处理方向和确定键，返回键由大厅统一处理。
- 从大厅到游戏结束的操作应能用上下左右、确定和返回完成。进入页面时设置清晰的默认焦点，所有可操作项都要能用方向键到达。至少支持 `DPAD_CENTER` 和 `ENTER` 作为确定键。确认类操作沿用松开时触发一次的行为，方向键长按是否连续操作由玩法决定。
- 返回键在游戏内用于暂停，默认焦点在「继续玩」，恢复时回到之前的操作位置。玩家可从暂停页回大厅。系统 Home 键和音量键交由系统处理。

## 游戏大厅布局

- **目标。** 九款游戏使用 3 列卡片网格：前六款在 960 × 540 dp 的应用区域内一屏全部可见，第七至九款向下滚动，不退回横向列表。每个游戏一张卡片，左栏 3 列网格，右栏固定详情面板。
- **画面构成。** 顶部标题栏 48 dp：应用图标、产品名、短标语「用遥控器选游戏，按确定键开玩」，右侧「遥控器与设备」。左栏标题行显示「所有游戏」和「共 9 款游戏」，下方为按使用频率排序的 3 列网格（前两行一屏，余下向下滚动）。每张卡片包含矢量或离线渲染位图预览（约 1.55:1，按 170 × 100 居中裁切）、游戏名和最多两行说明；系统字体放大到 1.3 倍时说明收为一行并省略，避免超出固定卡片高度；1.3 倍是已验证上限，更高倍率需重新检查详情面板。右栏 312 dp 详情面板包含选中游戏的大图（280 × 180）、名称、说明（最多三行，超出省略）和「开始游戏」按钮。底部保留方向键、确定键和返回键帮助。第 7 款起标题行追加「· 向下查看」，网格纵向滚动，不出现横向列表。
- **排序。** 卡片按本机使用次数从高到低排列，次数相同时保持 `GameCatalog` 中的登记顺序。每次从大厅进入游戏（卡片或「开始游戏」）记一次，数据保存在 `game-usage` SharedPreferences，键为游戏 ID；从游戏内「再来一局」和 Activity 重建不重复计数。首次启动或没有上次选择时，默认选中排序后的第一款游戏。回到大厅后立即按新顺序重排，焦点仍停在刚玩的游戏或来源按钮上。验证时清空应用数据后应按登记顺序显示；进入最后一款再回大厅，该游戏应排到第一并保持焦点；读取 `game-usage` 核对计数，并确认「再来一局」不重复计数。
- **卡片状态。** 普通卡片为深色面板和细边；右侧详情当前对应的卡片使用薄荷绿描边；遥控器焦点所在卡片使用金色 2 dp 描边和更亮的底色。焦点移到卡片上时右侧详情立即同步，不需要先按确定。
- **焦点路径。** 默认焦点仍在「开始游戏」。卡片网格内左右换列、上下换行，完整行的边缘按键停在原卡片，不完整最后一行按 DOWN 落到下一行最后一张卡片；第一行向上到「遥控器与设备」，最右列向右到「开始游戏」。「遥控器与设备」向下回「开始游戏」、向左回当前卡片；「开始游戏」向左回到当前卡片、向上回到标题栏。卡片与按钮都使用大厅统一的确定键松开触发；在卡片上按确定直接打开该游戏。回到大厅时恢复进入游戏前的卡片或按钮，Activity 重建后仍保留选中的游戏和焦点；恢复第三行卡片时自动滚动到该卡片。
- **尺寸与清晰度。** 大厅使用标准 View 和 dp 布局，预览图是矢量 drawable 或离线渲染位图；4K 显示配 1080p 界面时由系统按窗口分辨率合成，不涉及自绘 4K 缓冲区。
- **已验证。** 1080p 与 4K 配 1080p 界面下前六张卡片按 3 × 2 全部可见，第七至九款向下滚动，右侧 312 dp 详情面板无重叠、无横向滚动；默认焦点、卡片网格四向、回大厅焦点恢复、Activity 重建、使用频率排序和 1.3 倍字体均通过。临时第 7 张卡片验证过「· 向下查看」、滚动和重建后自动滚动；加入第八款「小熊赛车」后复验了滚动、焦点和详情面板；加入第九款「2048 星球」后复验了第三行三张卡片、滚动、焦点与详情面板。静态大厅 PSS 约 40 MB。

## 游戏目录

游戏规则、操作、界面、音频、排行榜和持久化细节以产品文档为准；本文件只保留跨游戏的工程约束。

| ID | 游戏 | 一句话 | 产品文档 |
| --- | --- | --- | --- |
| `memory-match` | 记忆翻牌 | 六张牌找三对，配对后保持正面 | [memory-match.md](docs/games/memory-match.md) |
| `remote-maze` | 遥控迷宫 | 五级迷宫，短按 / 长按移动并计时 | [remote-maze.md](docs/games/remote-maze.md) |
| `maze-race` | 双人竞速迷宫 | 两只手柄同屏竞速到终点 | [maze-race.md](docs/games/maze-race.md) |
| `star-fighter` | 星海战机 | 纵版射击，波次、首领、护盾和炸弹 | [star-fighter.md](docs/games/star-fighter.md) |
| `tetris-neon` | 新霓虹俄罗斯方块 | 10 × 20 标准方块，标准 / 疾风模式 | [tetris-neon.md](docs/games/tetris-neon.md) |
| `puzzle-park` | 拼图乐园 | 两个场景 14 关，交换式拼图，四档难度 | [puzzle-park.md](docs/games/puzzle-park.md) |
| `snake-garden` | 贪吃蛇乐园 | 8 关逐关吃点心，蓝莓护盾，动物只咬蛇头，数学题复活 | [snake-garden.md](docs/games/snake-garden.md) |
| `bear-racer` | 小熊赛车 | 四关四地图，真实照片背景，3D 小熊赛车躲障碍、收蜂蜜、过桥穿隧道 | [bear-racer.md](docs/games/bear-racer.md) |
| `merge-2048` | 2048 星球 | 4 × 4 滑动合并，陨石、星能星爆、回溯，漫游 / 星暴模式 | [merge-2048.md](docs/games/merge-2048.md) |

## 变更纪律

1. **先落文档，后改代码。** 游戏改动先在 `docs/games/<游戏 ID>.md` 的产品文档中写明目标、预期行为和验证方法；大厅或通用改动写在本文件的相关章节。文档更新后再开始实现。
2. **代码完成后做独立 code review。** 实现和自测完成后、提交前，由未参与实现的评审者（另一个代理、会话或人工）审查完整 diff、验证记录和文档，不能只读作者摘要。评审至少覆盖：规则与边界条件、输入与焦点、暂停/恢复与 Activity 重建、4K 与 1080p 绘制路径、音频和资源生命周期、排行榜及清空逻辑、性能与内存、异常路径和测试覆盖。评审意见要逐条处理：修复、补充测试，或在提交说明中记录不采纳的理由；存在未解决的阻塞问题时不得提交。
3. **记录实施经验。** 通用问题（构建、ADB、Activity 重建、手柄、排行榜流程）记入本文件「开发与调试经验」；某款游戏特有的绘制、输入或状态问题记入该游戏产品文档的「实施与验证记录」。记录现象、已确认的原因、解决办法和预防措施。
4. **评审通过先提交，验收后再推送和发版。** 独立评审通过且相应验证完成后，将本次变更的代码和文档一并提交到本地仓库，不自动推送；向用户报告提交哈希、构建与验证结果、遗留问题，等待用户验收确认。用户明确确认后，再推送 `main`，创建并推送 `v<versionName>` 标签，由 GitHub Actions 构建、签名并发布 Release。未验收的提交不得推送、不得打发布标签。

### 提交、验收与发布

- 代码和文档完成后只执行 `git commit`，不执行 `git push`，也不创建发布标签。
- 向用户报告提交哈希、构建和测试结果、需要在电视上复验的项目和遗留问题。
- 用户验收并明确确认后：推送当前分支；确认 `versionName` 与发布版本一致，创建带注释的标签 `v<versionName>` 并推送，等待 GitHub Actions 的 Build APK 工作流完成构建、固定证书签名和 Release 发布。
- 用户未确认前不得推送、不得打 `v*` 标签、不得发布 Release；紧急修复也必须先得到用户确认。
- 发布后核对 Release 附件：`game-lobby-<versionName>.apk`、包名、`versionCode`，以及签名证书与上一版一致。

## 开发与调试经验

### 开发顺序

1. 先写独立的规则和状态，再接 `GameSession`，最后注册大厅入口。以 `MemoryBoard` 和 `MemoryGame` 为例，规则可直接在 JVM 上验证配对、误操作、胜负、重开和状态往返，界面改动时再跑电视端流程。新增随机玩法也可以先检查多轮生成的关卡是否满足规则。
2. 先画出遥控器的焦点路径。棋盘、卡片网格和暂停菜单有明确的邻接关系时，用 `setNextFocus…Id` 固定方向，并使边缘按键停在可预期的位置。恢复时保存稳定的游戏 ID 和控件索引（或业务 ID），页面重建后再请求对应控件的焦点。校验「从游戏卡片进入 → 暂停 → 回大厅」能回到原卡片。
3. 按键到达与游戏响应可以分别排查。先在「遥控器与设备」确认键值和 DOWN/UP，再检查控件焦点、事件是否被消费以及点击回调。标准按钮沿用 Activity 的确定键处理，在同一按键、同一设备、同一次按压对应的松开事件到达时触发一次。自定义实时玩法若消费方向或确定键，应成对处理按下与松开，并在暂停时清空持续按键状态。
4. 让 `pause()` 和 `resume()` 可重复调用。暂停时取消待执行回调，并保存剩余时长。恢复时只重新调度一次。翻牌用 `SystemClock.uptimeMillis()` 计算短延时，保存在 `Bundle` 中的是剩余时间、牌面和焦点索引。分别测试游戏内暂停、系统 Home 后重新打开，以及 Activity 重建，避免恢复时重复计时或丢失局面。

### 大厅卡片排序与默认选中

- **构造参数与字段同名。** 加入「没有上次选择时默认选中排序后的第一款」后，`LobbyView` 构造函数末尾仍调用 `select(selected)`，这里读到的是构造参数而不是字段；全新启动传入 null 时会在详情面板渲染处空指针崩溃。默认值应写进字段，并在末尾调用 `select(this.selected)`。
- **必须验证首次启动。** 清空应用数据后冷启动，确认大厅能正常显示且默认详情是排序后的第一款；只测「进入游戏再回大厅」不会覆盖构造参数为 null 的路径。
- **固定卡片高度与系统字体。** 卡片固定 184 dp，系统字体 1.3 倍时两行说明会超出卡片被裁切。按 `fontScale` 把卡片说明收为一行并省略后不再裁切，详情面板仍显示完整说明；改卡片高度或字号时要重拍 1.3 倍截图。

### ADB 与虚拟手柄

- 短按用 `adb shell input keyevent KEYCODE_DPAD_CENTER`；`--longpress` 实际只按住约 0.44 秒，适合验证“按住不重复触发”或短时按压；需要验证超过 0.42 秒的连续输入或长按连发时，用下述 `uinput` 虚拟手柄或摇杆保持。`input gamepad keycombination -t <毫秒>` 需要至少两个键码。
- `uinput -` 从 stdin 读 JSON，进程退出会销毁虚拟设备，需保持 stdin 打开。注册对象的 `bus` 用 `"USB"`，`configuration.data` 是整数数组；负轴值要提供 `abs_info` 的 `minimum` / `maximum` / `value` / `fuzz` / `flat` / `resolution`；注入事件用扁平 `"events": [type, code, value, 0, 0, 0]`。注册后等约 1 秒再注入，否则 InputReader 可能尚未创建设备。
- 两只同名手柄测试时给每只指定不同的 `port`，否则 InputReader 可能把两个事件节点合并成一个 Android 设备；用诊断页按键日志里的设备 ID 核对来源。
- 手柄按键的 down/up 要成对注入，确认动作只在 up 时触发一次。

### 虚拟手柄与动态界面验证

- **`uinput` 的设备能力用 `UI_SET_*` 数字配置。** Android TV 14 模拟器上的 `uinput -` 读取 `configuration` 时，`type` 必须是数字控制码（`100`=UI_SET_EVBIT、`101`=UI_SET_KEYBIT、`103`=UI_SET_ABSBIT），`data` 是整数键值/轴值数组；写成字符串或事件类型（1/3）会报 `Error reading in object`，或设备创建成功但 `getevent -pl` 看不到任何 KEY/ABS 能力、InputReader 不产生事件。用 `getevent -pl` 核对能力后再注入；`bus` 用 `"USB"`，`abs_info` 的 `code` 用整数轴号，`minimum`/`maximum`/`value` 等字段齐全。两只手柄同时测试时分别给不同 `port`。
- **单键长按不足以验证连发。** `input keyevent --longpress` 实际只按住约 0.44 秒，接近 0.42 秒连发延迟时只能产生一次滑动，不能据此判断长按连发失效；用 `uinput` 保持按下 1.5–2 秒，或手柄左摇杆/HAT 保持推动，再核对步数/分数。`input gamepad keycombination` 至少要求两个键码，单键长按也要改用 `uinput`。
- **动画界面上 `uiautomator dump` 可能失败或读到旧文件。** 结算页按钮有呼吸动画、清空确认有遮罩和脉冲，`uiautomator dump` 常报无法取得 idle state，脚本若直接读旧 `/sdcard/ui-merge.xml` 会误判。验证时检查 dump 返回文本，或改用截图 + `run-as` 读取 SharedPreferences 断言；暂停页、设备页等静态界面可正常 dump。测试脚本不要复用上一步的 dump 文件。
- **HAT 与十字键去重、断开后重连。** 虚拟手柄的 HAT 轴可能同时触发 DPAD 键事件或轴事件；游戏应在一方按住时抑制另一方，并在松开/断开后等回中再重新接收。`InputManager.InputDeviceListener` 在设备移除/添加时清空持续输入并取消“等待回中”状态，否则断线后会被卡在阻塞态或重连无效。
- **Activity 重建与系统设置。** 本机 TV 模拟器上 `settings put global always_finish_activities 1` 没有让 `MainActivity` 在 Home 后销毁；可用 `wm size 1600x900` 再 `wm size reset` 稳定触发配置变更重建，`logcat` 会出现 `Config changes=` 与 `finishDrawing of relaunch`。验证进程被杀后的状态恢复用 Home 后 `am kill <包名>` 再 `am start`，进程号变化而 ActivityRecord 保留；`run-as` 读取 `game-usage` / 游戏排行可确认没有重复写入。
- **音频和帧率的可复现核对。** `dumpsys audio` 的 `AudioPlaybackConfiguration` 可按包名和 `state` 核对同一 `sessionId` 的 `started → paused → started`，回大厅后应无活动 MediaPlayer/SoundPool；`dumpsys gfxinfo <包名>` 统计的是整段采样帧，比较 1080p 回退时要在同机同负载下测一个现有游戏作基线（本次 Tetris 约 21 ms，2048 回退约 22 ms；4K SurfaceView 为 16 ms）。4K 缓冲区尺寸用 `dumpsys SurfaceFlinger` 的 `geomBufferSize`/缓冲区列表核对，因为 1080p 逻辑界面的 `screencap` 只输出 1920 × 1080。

### 动态界面与 Activity 重建

- 局内计时每 0.1 秒刷新时，电视模拟器上的 `uiautomator dump` 可能报 `could not get idle state`；改用测试端 `UiAutomation.getRootInActiveWindow()` 或截图核对。
- 验证 Activity 重建可在 TV 模拟器上用 `wm size 1600x900` 再 `wm size reset` 稳定触发（本机实测 `always_finish_activities` 未能让 MainActivity 在 Home 后销毁）；验证后恢复设置。
- 重建测试要覆盖游玩、暂停和结算页；持续按键状态、计时、音频和焦点都要恢复。
- 暂停音频不要销毁 SoundPool / MediaPlayer：用 `autoPause()` / `pause()`，恢复时 `autoResume()` / `start()`，只有离开游戏时 `dispose()` 才 release。`dumpsys audio` 应显示同一 sessionId 从 paused 回到 started。
- 临时调试按键或注入入口要经过大厅转发，并在提交前移除，正式代码不能保留调试入口。

### 自绘游戏的边界、音效与手柄经验

- **道具改变棋盘后也要重新判定死局。** 2048 星爆会清陨石并翻倍星核，可能拆掉最后一组可合并/可移动的星核；只在滑动路径判定无路可走会留下 `PLAYING` 且无合法方向、能量清零、回溯清空的死局。改动任何会改变盘面的道具或状态后，都要像滑动一样重新判定目标与无路可走，并让 `restore` 校验「进行中必须可动、未达成目标的失败必须无路可走、达成目标允许仍有路」。独立评审的自定义 fuzz（含道具/撤销）比只测作者用例更容易命中这类状态机漏洞。
- **一次操作的多音效回调要有统一治理。** 2048 的滑动会依次回调合并、击碎、星爆、目标、就绪、失败，长按连发还会在 150 ms 内重复合并；只检查单个音效峰值不够，按实际波形×增益求和可超过满幅。可用单通道优先级：新音效先停止上一个，**只在一个很短的同操作窗口（约 100 ms）内**按优先级丢弃低优先级回调，窗口外的独立操作必须停止旧音效并播放；否则目标的 1.85 s、失败 1.24 s 等长音效会把结算按钮和下一局开头全部吞掉。再按「最大单音效峰值 + 音乐」核算预算；连发同音效也要停止上一路，不能只靠节流。
- **手柄双上报与双手柄要按设备维护。** 同一手柄可能把十字键同时报成按键和 HAT 轴；HAT 回中事件必须无条件解除阻断（不能放在 220 ms 窗口的早退之后），按键与 HAT/摇杆的同方向动作需短窗口去重，否则会吞掉后续第一次摇杆推动或一次 D-pad 滑两次。多手柄时按设备 ID 保存按键计数与轴状态，另一只柄回中/松开不会清掉第一只的持续输入；两柄重叠按确定时以最后一次按下为准，且必须先判断 up 是否匹配当前按压，不能因先按者松开而清掉后按者的确认状态。用 `uinput` 分别覆盖「键先到/轴先到」「D-pad 后立即推摇杆」「两柄同方向保持/一柄回中」比只做单次顺序操作有效。
- **虚拟手柄的 HAT/按键都要实测。** 只注入 HAT 轴或只注入按键都不足以覆盖双上报；同一次按下同时注入按键和 HAT，并分别调整先后顺序，核对步数/分数只变化一次。

### 计时和排行榜的验证

- 成绩写入使用同步 `commit()`，避免结束时进程被回收而丢成绩；同一 runId 只记录一次。
- 验证排行榜时先用 `run-as` 写入 12 条记录，再完成一局低分：结算页应显示前十名、省略号和第 13 名当前行，当前行同时有金色底和「本局」标记。
- 计时分别覆盖暂停、Home 后重建、收集宝石 / 完成关卡和重开；每个等级或难度单独核对榜单与最短耗时。

### 回归顺序

1. **本地构建**。使用 Gradle Wrapper 和已配置的 JDK 17 或 21，运行 `./gradlew :app:assembleDebug :app:lintDebug`。遇到 SDK 缺失先核对 `ANDROID_HOME` 或 `local.properties`，以及 Platform 35 和 Build Tools 35.0.0 是否齐全。离线构建前需已有 SDK 和 Gradle 依赖缓存。
2. **Android TV 模拟器**。用 1920 × 1080、320 dpi 检查布局。页面切换后先确认新页面和默认焦点，再发送下一个按键，可用 `uiautomator dump` 检查焦点、牌面和文案；带持续动画的结算/清空页改用截图与 SharedPreferences 核对。Activity 重建用 `wm size 1600x900` 再 `wm size reset` 触发，验证后恢复设置。
3. **目标电视**。用原装遥控器检查安装或覆盖升级、桌面入口、四方向移动、确定键短按与长按、暂停恢复、游戏结束和回大厅。保留机型、系统版本、APK 版本与实测结果。用模拟器结果排查通用交互，用 MiTV-ASTRO 真机确认固件、遥控器和设备性能。
4. **交付检查**。从构建目录取 `game-lobby-<版本号>.apk`，确认 `output-metadata.json` 指向同名文件。改过命名规则后做一次干净构建，避免拿到旧包。用 `apksigner verify` 验签，用 `aapt dump badging` 核对应用名、应用 ID、版本和电视启动入口。文件名使用产品名和版本，测试阶段仍使用当前调试签名。
