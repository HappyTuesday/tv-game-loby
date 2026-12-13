# 3D 小熊与赛车素材

- `racer.png`：1600 × 1800 透明背景赛车精灵，Blender 5.3.1 程序化建模并渲染。
- `racer_anchor.json`：赛车后轴接地点在画面中的归一化锚点（当前 `anchor_x=0.47537`，`anchor_y=0.13042`，后方跟随视角，四轮朝前）。
- 建模/渲染脚本：`tools/model_bear_racer.py`。
- 授权：项目原创，随项目分发；不包含第三方模型、贴图或采样。
- 重新生成：`/Applications/Blender.app/Contents/MacOS/Blender -b -P tools/model_bear_racer.py -- --final`，然后用 `cwebp -q 92 -alpha_q 100 racer.png -o app/src/main/res/drawable-nodpi/bear_racer_rider.webp`。
