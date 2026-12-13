# 3D 小熊与单车素材

- `rider.png`：1600 × 1800 透明背景角色精灵，Blender 5.3.1 程序化建模并渲染。
- `rider_anchor.json`：角色后轮接地点在画面中的归一化锚点（当前 `anchor_x=0.46973`，`anchor_y=0.09321`，后方跟随视角，自行车双轮朝前）。
- 建模/渲染脚本：`tools/model_bear_bike.py`。
- 授权：项目原创，随项目分发；不包含第三方模型、贴图或采样。
- 重新生成：`/Applications/Blender.app/Contents/MacOS/Blender -b -P tools/model_bear_bike.py -- --final`，然后用 `cwebp -q 92 -alpha_q 100 rider.png -o app/src/main/res/drawable-nodpi/bear_bike_rider.webp`。
