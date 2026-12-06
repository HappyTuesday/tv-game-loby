# 游戏大厅

## 产品背景

游戏大厅是给孩子玩的电视小游戏集合，先适配小米电视，通过单个 APK 在目标电视上安装和调试。孩子用原装遥控器从大厅选游戏、游玩、暂停和返回。当前版本包含三个离线游戏：六张牌记忆翻牌、遥控迷宫和双人竞速迷宫。手柄列表、摇杆轴值、设备信息和按键日志从大厅右上角的「遥控器与设备」打开。

## 产品名称、图标和说明

- 当前产品名为「游戏大厅」。系统应用名、大厅标题和电视横幅统一使用该名称。
- 工程名为 `GameLobby`。交付给电视安装的 APK 命名为 `game-lobby-<版本号>.apk`，版本取自 `versionName`。
- 产品说明为「给孩子玩的电视小游戏。用遥控器选游戏，按确定键就能玩。」
- 图标采用深蓝圆角底、薄荷绿方向键和黄色星星。系统图标是 `app/src/main/res/drawable/app_icon.xml`，电视横幅是 `app/src/main/res/drawable-xhdpi/tv_banner.png`（320 × 180 px），沿用同一图标并带产品名称。更新品牌时同步检查这两项资源、`app_name` 和大厅文案。

## 工程与构建

- Android 原生 Java 工程，界面使用标准 Android View 和 Button，代码以 Java 8 语言级别编译。当前没有第三方运行时依赖、原生库或应用权限声明，翻牌可以离线运行。
- 单模块 `:app`，应用 ID 和 Java 命名空间均为 `tv.gamelobby.android`。Gradle Wrapper 8.13、Android Gradle Plugin 8.12.0、`compileSdk 35`、`targetSdk 34`、`minSdk 21`。使用 JDK 17 或 21、Android SDK Platform 35 和 Build Tools 35.0.0。
- `app/src/main/AndroidManifest.xml` 声明横屏，并保留 `LEANBACK_LAUNCHER` 和 `LAUNCHER` 入口。触摸屏为可选设备能力。
- `MainActivity.java` 管理页面导航、通用暂停、应用生命周期和确定键处理。`LobbyView.java` 根据 `GameCatalog.java` 渲染游戏介绍与可横向滚动的游戏列表。`RemoteDiagnostics.java` 记录最近五条按键事件和设备信息。`MemoryGame.java` 实现牌局界面与配对翻回计时，`MemoryBoard.java` 管理规则与局内状态。
- 执行 `./gradlew :app:assembleDebug :app:lintDebug`。在 `app/build/outputs/apk/debug/` 下获取调试签名 APK。0.1.2 更换应用 ID，会作为独立应用安装。后续需要覆盖安装时，沿用应用 ID 和签名，并递增 `versionCode`。

## 技术栈选型

当前优先级是保证同一个 APK 可在小米电视上离线安装和游玩。0.2.0 大厅继续使用 Android 原生 Views，游戏目录、局内逻辑与大厅导航已拆开。首次引入 Kotlin 时优先用于独立游戏规则。需要更复杂的大厅布局或焦点交互时，优先评估 Compose for TV，可逐屏接入现有 View 工程。需要持续绘制的轻量 2D 玩法可用 Android Canvas。新依赖需核对 `minSdk` 并在目标电视上验证焦点移动和返回行为。[Android Kotlin 指南](https://developer.android.com/kotlin/first) · [Compose for TV 指南](https://developer.android.com/training/tv/playback/compose) · [Compose 与 View 互操作](https://developer.android.com/develop/ui/compose/migrate/interoperability-apis/compose-in-views)

| 方案 | 何时值得采用 | 目标电视需要验证 |
| --- | --- | --- |
| Kotlin + Compose for TV，局内按需使用 Canvas | 回合制、益智、轻量 2D，继续使用原生电视入口和按键处理 | 默认焦点、焦点恢复、设备上的流畅度和依赖所需 API。[Compose for TV 指南](https://developer.android.com/training/tv/playback/compose) |
| TypeScript + WebView | 有可复用的 HTML5 游戏，或确定要同时面向浏览器 | 实机 WebView 版本、离线资源、按键映射、音频和 Canvas 或 WebGL 渲染。[Android WebView 指南](https://developer.android.com/develop/ui/views/layout/webapps/webview) |
| Godot 4 + GDScript | 玩法需要场景编辑器、碰撞或大量精灵动画时，优先试做一个 2D 关卡 | 用包含 `armeabi-v7a` 的 APK 验证安装和遥控器，实测 Compatibility 渲染器所需的 OpenGL ES 3.0、帧时间和内存。[Godot 系统要求](https://docs.godotengine.org/en/stable/about/system_requirements.html) |
| Unity 6 + C# | 明确需要复杂 3D，或已有 Unity 项目和素材可以复用 | Unity 提供 ARMv7 和 Android TV 相关选项。真机需验证启动时间、内存、图形驱动和 D-pad 操作。[Unity Android Player 设置](https://docs.unity.com/en-us/engine/6000.0/manual/platform-specific/android/getting-started/class-player-settings) |

目前的真机结果只覆盖现有原生实现。引入新渲染方案时，先用代表性玩法在 MiTV-ASTRO 上验证冷启动、按键响应和暂停恢复，并记录实际帧时间和内存占用。

## 电视画面清晰度约束

- **布局按 dp，绘图按实际像素。** 大厅、文字、左侧信息栏和遥控器焦点沿用系统布局。新增或修改自绘游戏时，读取当前显示模式的物理尺寸和整屏逻辑尺寸，据此计算游戏区域占用的物理像素。布局尺寸、棋盘格数与绘图分辨率分别处理。
- **4K 显示、1080p 界面时，游戏内容应直接按目标分辨率绘制。** 在此配置下，棋盘缓冲区的宽、高应分别约为棋盘布局像素的两倍。用目标缓冲区坐标绘制线条，并按最终显示尺寸栅格化矢量角色和道具，避免放大低分辨率整帧或精灵缓存。现有迷宫在 API 26 及以上使用独立的 `SurfaceView`，可参考 `MazeView`。
- **保留普通绘制路径。** 原生 1080p 电视以及逻辑尺寸已匹配物理尺寸的设备按布局像素绘制。高清绘图不可用时回退到普通 View，继续支持方向键、长按、暂停和焦点恢复。
- **清晰度变更须核验两种显示配置。** 分别验证 4K 显示配 1080p 界面、原生 1080p 显示，记录显示模式、游戏区域布局尺寸和实际缓冲区尺寸。迷宫可在「遥控器与设备」查看后两项。MiTV-ASTRO 真机验收时观察静止和滑行中的墙边、角色轮廓、宝石切面，同时检查操作流畅度。模拟器基准见下文「迷宫清晰度的验证」。

## 技术验证结果

- **小米真机**已成功安装并运行 0.1.0。用户照片显示型号 `MiTV-ASTRO`，Android 14（API 34），系统构建版本 `UD2A.240505.001.W1.OS4.0.1.0.USTAATV`。
- 真机上报显示模式为 3840 × 2160 @ 60 Hz，应用布局区域为 1920 × 1080 px、320 dpi，约 960 × 540 dp。用 dp 布局，以该应用区域验证文字和焦点框，避免按 4K 屏幕像素硬编码界面。60 Hz 是设备显示模式，游戏帧率需单独实测。
- 真机上报 ABI 为 `armeabi-v7a`、`armeabi`。现有 Java APK 无需按 ABI 分包。以后引入游戏引擎、JNI 或包含 `.so` 的依赖时，面向该电视的安装包必须包含 `armeabi-v7a` 版本，仅提供 `arm64-v8a` 的原生库无法在这台电视上使用。
- 真机照片捕捉到确定键 `KEYCODE_DPAD_CENTER`（23）和右键 `KEYCODE_DPAD_RIGHT`（22）的按下及松开。诊断面板的 `UP` / `DOWN` 表示松开 / 按下，`r=` 表示重复次数，毫秒数为按住时长。
- **Android TV 14 模拟器**已验证安装、电视启动入口、四个方向键、`DPAD_CENTER`、`ENTER`、`NUMPAD_ENTER`、确定键长按、暂停恢复焦点、回大厅、通关和重新开始。
- **0.2.0** 已在 Android TV 14 模拟器复验大厅默认焦点、游戏目录、诊断入口、长按、暂停和通关。系统销毁并重建 Activity 后，牌面和焦点可恢复。
- **0.5.0 双人竞速迷宫**已在两台 Android TV 14 模拟器用两只同名虚拟手柄分别验证加入、同时移动、十字键和左摇杆、断线补位、暂停和 Activity 重建、两方获胜、重赛及回大厅。1920 × 1080 显示下棋盘布局与绘图均为 1544 × 1060，3840 × 2160 显示配 1920 × 1080 界面时同一布局使用 3088 × 2120 缓冲区。两只 GameSir 在 MiTV-ASTRO 上的映射仍待实测。
- 现有真机反馈确认了安装与启动，未记录具体安装菜单和启动入口。新版桌面名称、图标和横幅，以及返回键、方向键长按和完整牌局，在目标电视上仍需复验。U 盘安装按 [README 的步骤](README.md) 操作，未知来源授权由电视系统根据安装来源处理。

## 新增游戏时

- 建立独立的游戏规则类和 `GameSession` 实现。在 `GameCatalog.GAMES` 注册稳定的游戏 ID、名称与说明的字符串资源、封面资源和创建方法。参考 `MemoryGame::new`，大厅会自动生成对应的介绍和游戏卡片，无需改 Activity。
- `GameSession.view()` 返回局内根视图。`resume()` 恢复默认或上次的控件焦点并启动所需计时，`pause()` 停止计时、动画和持续按键状态。`saveState()` 用 `Bundle` 保存能恢复牌局的最小状态，创建方法接受该状态。实时玩法可通过 `onKeyEvent()` 处理方向和确定键，返回键由大厅统一处理。
- 从大厅到游戏结束的操作应能用上下左右、确定和返回完成。进入页面时设置清晰的默认焦点，所有可操作项都要能用方向键到达。至少支持 `DPAD_CENTER` 和 `ENTER` 作为确定键。确认类操作沿用松开时触发一次的行为，方向键长按是否连续操作由玩法决定。
- 返回键在游戏内用于暂停，默认焦点在「继续玩」，恢复时回到之前的操作位置。玩家可从暂停页回大厅。系统 Home 键和音量键交由系统处理。

## 变更纪律

1. **先落文档，后改代码。** 先在相关文档中写明本次变更的目标、预期行为和验证方法，再开始实现。
2. **记录实施经验。** 实施中遇到困难时，将问题现象、已确认的原因、解决办法和预防措施记入本文件的「开发与调试经验」，供后续开发查阅。
3. **验证后提交并推送。** 实施完成并通过相应验证后，将本次变更的代码和文档一并提交，并推送到远程仓库。

## 开发与调试经验

### 开发顺序

1. 先写独立的规则和状态，再接 `GameSession`，最后注册大厅入口。以 `MemoryBoard` 和 `MemoryGame` 为例，规则可直接在 JVM 上验证配对、误操作、胜负、重开和状态往返，界面改动时再跑电视端流程。新增随机玩法也可以先检查多轮生成的关卡是否满足规则。
2. 先画出遥控器的焦点路径。棋盘、横向列表和暂停菜单有明确的邻接关系时，用 `setNextFocus…Id` 固定方向，并使边缘按键停在可预期的位置。恢复时保存稳定的游戏 ID 和控件索引（或业务 ID），页面重建后再请求对应控件的焦点。校验「从游戏卡片进入 → 暂停 → 回大厅」能回到原卡片。
3. 按键到达与游戏响应可以分别排查。先在「遥控器与设备」确认键值和 DOWN/UP，再检查控件焦点、事件是否被消费以及点击回调。标准按钮沿用 Activity 的确定键处理，在同一按键、同一设备、同一次按压对应的松开事件到达时触发一次。自定义实时玩法若消费方向或确定键，应成对处理按下与松开，并在暂停时清空持续按键状态。
4. 让 `pause()` 和 `resume()` 可重复调用。暂停时取消待执行回调，并保存剩余时长。恢复时只重新调度一次。翻牌用 `SystemClock.uptimeMillis()` 计算短延时，保存在 `Bundle` 中的是剩余时间、牌面和焦点索引。分别测试游戏内暂停、系统 Home 后重新打开，以及 Activity 重建，避免恢复时重复计时或丢失局面。

### 迷宫清晰度的验证

Android TV 的显示模式、应用布局和棋盘绘图缓冲区可能各有不同的尺寸。0.4.1 在 Android TV 14 模拟器上以 3840 × 2160 显示、1920 × 1080 布局运行时，游玩页棋盘布局为 1622 × 1060，绘图缓冲区为 3244 × 2120。此时 ADB 截图仍是 1920 × 1080。核验高清路径时，先从迷宫返回大厅，在「遥控器与设备」对照最近的棋盘布局与绘图尺寸，再在目标电视上观察墙边、机器人和宝石。该模拟器的 4K 电视镜像在执行 `wm size reset` 后仍报告 1080p 界面，验证普通绘制路径时使用物理显示模式为 1920 × 1080 的模拟器。

### 双手柄的验证

0.5.1 的「遥控器与设备」与双人迷宫使用同一手柄识别条件。Android TV 14 模拟器上已验证两只同名手柄分别上报 A/B、X、肩键、十字键轴、摇杆反向输入和回中，以及断开、重连和从桌面返回后的列表刷新。诊断页先截获手柄测试按键，避免短按 A 触发「回大厅」或短按 B 直接退出。遥控器返回及手柄 B 按住一秒再松开均可退出诊断。

Android TV 14 模拟器上，用 `uinput` 注册两只同名、同 VID/PID 且未指定端口的虚拟手柄时，InputReader 将两个事件节点合并为一个 Android 设备，第二只手柄按 A 仍只占玩家 1 的位置。测试时给两只设备指定不同的 `port`，用应用按键日志里的设备 ID 核对来源，再检查同时移动、拔掉一只和重新加入。目标电视上也要以两只实体手柄实际送达的设备 ID 为准。

双人比赛结束后，仍按住方向键的玩家可能让焦点从「再来一局」跳回棋盘。结算时将棋盘移出焦点导航，重赛时恢复。验收时在胜者出现后让另一只手柄再按方向键，再按 A 确认能重开。

### 计时和排行榜的验证

局内时钟每 0.1 秒更新一次，电视模拟器上的 `uiautomator dump` 可能报 `could not get idle state`，而设备上仍留有上次导出的 XML。验证动态界面时，用测试端的 `UiAutomation.getRootInActiveWindow()` 直接读取当前控件树，或用截图核对画面。验证计时要分别覆盖暂停、Home 后重建、收集宝石和重开，并核对每个等级的榜单与最短耗时。

### 回归顺序

1. **本地构建**。使用 Gradle Wrapper 和已配置的 JDK 17 或 21，运行 `./gradlew :app:assembleDebug :app:lintDebug`。遇到 SDK 缺失先核对 `ANDROID_HOME` 或 `local.properties`，以及 Platform 35 和 Build Tools 35.0.0 是否齐全。离线构建前需已有 SDK 和 Gradle 依赖缓存。
2. **Android TV 模拟器**。用 1920 × 1080、320 dpi 检查布局。在 Android TV 模拟器上可用 `adb -s <设备序列号> shell input keyevent KEYCODE_DPAD_CENTER` 模拟短按，用 `input keyevent --longpress KEYCODE_DPAD_CENTER` 模拟长按。页面切换后先确认新页面和默认焦点，再发送下一个按键，可用 `uiautomator dump` 检查焦点、牌面和文案。模拟器可临时开启「不保留活动」验证重建，验证后恢复该设置。
3. **目标电视**。用原装遥控器检查安装或覆盖升级、桌面入口、四方向移动、确定键短按与长按、暂停恢复、游戏结束和回大厅。保留机型、系统版本、APK 版本与实测结果。用模拟器结果排查通用交互，用 MiTV-ASTRO 真机确认固件、遥控器和设备性能。
4. **交付检查**。从构建目录取 `game-lobby-<版本号>.apk`，确认 `output-metadata.json` 指向同名文件。改过命名规则后做一次干净构建，避免拿到旧包。用 `apksigner verify` 验签，用 `aapt dump badging` 核对应用名、应用 ID、版本和电视启动入口。文件名使用产品名和版本，测试阶段仍使用当前调试签名。
