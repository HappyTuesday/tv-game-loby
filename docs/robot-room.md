# 机器人闯关 · 引擎验证

目标是在同一离线 APK 里从原生大厅进入一个 Godot 4 + GDScript 房间。保留 minSdk 21，选择官方 4.4.1.stable Android AAR。该版 Compatibility 使用 OpenGL ES 3.0，4.5.1 的官方 Android 构建已将最低 API 提至 24。[4.4.1 构建配置](https://github.com/godotengine/godot/blob/4.4.1-stable/platform/android/java/app/config.gradle) · [4.5.1 构建配置](https://github.com/godotengine/godot/blob/4.5.1-stable/platform/android/java/app/config.gradle) · [Android 嵌入说明](https://docs.godotengine.org/en/4.4/tutorials/platform/android/android_library.html)

孩子用方向键驾驶机器人，在开关旁松开确定键开门，避开巡逻机器人，穿门取得宝石。撞墙或碰到关门应有即时反馈，碰到巡逻者能从头重试，取宝后能再玩。角色、巡逻者、门、开关和宝石用可实例化场景布置。返回打开大厅样式的暂停菜单，继续时恢复原局，回大厅时恢复入口焦点。Home 和 Activity 重建应保留机器人位置、门和巡逻进度。

验证时分别检查 4K 显示配 1080p 布局与原生 1080p 下的实际 Surface 缓冲区、场景渲染尺寸和焦点。记录短按、长按、碰撞、重试、开门、取宝、暂停、Home、退出重进和冷启动；验签并核对应用 ID、minSdk、入口、最终包的 ARMv7 库、离线资源和包体增量。用可用电视或模拟器采集帧间隔和内存，分别列出测量条件与待真机复验项。

## 交付与编辑

![电视模拟器中的能量工坊](robot-room.png)

0.5.0（versionCode 9）沿用大厅应用 ID 和调试证书。大厅原生卡片创建 `RobotGame`，按需启动同包内未导出的 `RobotActivity`。引擎和 GDScript 在 `:robot` 进程中运行，AndroidX Fragment 托管 GL Surface，原生标题、提示和通用暂停菜单沿用 dp 布局。按住方向会连续行走，三种确定键均在对应的松开事件触发。没有 ES 3.0 的设备可在大厅看到提示并返回。

用 Godot 4.4.1 打开 `games/robot-room/project.godot`，在 `room/workshop.tscn` 编辑房间。地面采用 88 单位网格，首格中心为 (84, 64)。机器人、巡逻者、开关、门、宝石和墙块是六个可单独编辑的 PackedScene。门与四块墙组成贯穿房间的隔断。巡逻者实例的 `route` 和 `cycle_ticks` 控制轨道与周期。复制已有房间进行了一次内存中的变体验证，改动开关位置、宝石位置和巡逻位移三个属性，原有脚本能在新位置触发开关并取宝。此验证覆盖同类房间布置，未测量设计师手工编辑耗时。

在编辑器中可用方向键和 Enter 试玩。修改源码后执行以下命令，提交场景源码、UID 和导出的 PCK。日常 Android 构建直接使用已提交的 PCK。

```sh
GODOT=/path/to/godot-4.4.1 games/robot-room/pack.sh
./gradlew :app:assembleDebug :app:lintDebug
```

## 可安装包

- 调试 APK 为 `app/build/outputs/apk/debug/game-lobby-0.5.0.apk`。本次交付实测 57,782,615 字节（55.11 MiB），0.4.1 调试基线为 173,153 字节，增加 54.94 MiB。两包证书 SHA-256 相同。
- `output-metadata.json` 文件名一致。`apksigner verify --verbose` 通过 v1、v2。`aapt dump badging` 显示应用名「游戏大厅」、ID `tv.gamelobby.android`、minSdk 21、targetSdk 34，以及 MainActivity 的电视入口。`aapt dump permissions` 显示零项权限。
- APK 内含 ARMv7 和 ARM64 的 `libgodot_android.so`、`libc++_shared.so`，对 ARMv7 文件头复核为 ELF32 ARM EABI5。引擎信息和第三方许可随包交付。交付 APK 的 SHA-256 为 `3b6aa773f236df30739b89459bbeb668d99dba8c79b3d1bf328ce8e8d5362516`。

## Android TV 14 模拟器实测

Apple M3 主机，ARM64 Android TV API 34、320 dpi、60 Hz，模拟器使用 host GPU，Godot 日志为 OpenGL ES 3.0 Compatibility。这两组测量均使用上面的调试包。逻辑布局均为 1920 × 1080。

| 指标 | 1080p 显示 | 4K 显示 |
| --- | ---: | ---: |
| 游戏 Surface 布局 | 1920 × 916 | 1920 × 916 |
| GL Surface 回调与 Godot 最终窗口 | 1920 × 916 | 3840 × 1832 |
| 大厅冷启动，3 次（ms） | 177 / 182 / 149 | 192 / 155 / 178 |
| 从卡片启动冷引擎到首个场景绘制，3 次（ms） | 817 / 835 / 796 | 854 / 824 / 844 |
| 游戏 Surface 呈现帧间隔 P50 / P95（ms） | 16.65 / 17.18 | 16.67 / 17.19 |
| 引擎进程 / 大厅进程 PSS（KiB） | 131,847 / 43,297 | 131,846 / 42,989 |

每组冷启动前执行 `am force-stop tv.gamelobby.android`，大厅取 `am start -W` 的 TotalTime。引擎取系统启动 RobotActivity 到 GDScript 首次 `RenderingServer.frame_post_draw` 的日志时间差。该样本保留系统文件缓存。帧间隔取巡逻者持续移动时 `dumpsys SurfaceFlinger --latency '<游戏的 BLAST SurfaceView 层>'` 中 127 个有效实际呈现时间戳的 126 个相邻差。PSS 由 `dumpsys meminfo <进程名>` 在同一场景采集。显示模式由 `dumpsys display` 检查，布局、实际 GL 缓冲区和 Godot 窗口可用 `adb logcat -s RobotRoom godot` 对照。960 × 480 是设计坐标，场景使用 canvas_items 在最终尺寸绘制多边形。

两种显示配置均通过 ADB 方向键、长按、确定、返回和 Home 实际游玩。测试包括碰墙、关门阻挡、启动开关、撞巡逻者失败、重试、绕过巡逻轨道、穿门取宝、胜利后再玩、回大厅恢复原卡片及二次进入。以 `DPAD_CENTER`、长按 `ENTER` 和 `NUMPAD_ENTER` 分别覆盖确认操作。1080p 额外验证了从暂停页回桌面，回收后台进程后从电视入口恢复，恢复后「继续玩」获得焦点，机器人仍在 (2, 2)，门仍开启，巡逻从保存相位继续。也从记忆翻牌复验了共用暂停菜单。

## 采用建议与真机复验

可继续用 Godot 试制有多个可复用机关、巡逻路径或联动关系的 2D 关卡。这个房间已经验证场景编辑、原生导航、离线装载与物理分辨率绘制。调试包增加约 55 MiB，房间内引擎进程 PSS 约 129 MiB。简单翻牌和迷宫可继续沿用原生实现。

本次 ADB 只连接了 ARM64 模拟器。MiTV-ASTRO 的 32 位引擎加载、原装遥控器键感、4K 下运动轮廓、冷启动、连续游玩帧时间和内存仍需用交付包复验。开门后按 Home、回到原局取宝、暂停回大厅并二次进入，可在一条验收路径中检查焦点和资源释放。确认这些结果后再决定扩大采用范围。另需留意 lint 提示的 4.4.1 ARM64 C++ 库 16 KiB 对齐问题，面向新款 16 KiB 页设备前应单独评估升级或重编引擎。
