# 小熊赛车 · 素材与模型来源

## 0.16.0 实时 3D 原创资产

- `racer.brm` 来自 `tools/model_bear_racer_3d.py`，使用 Blender 3.3.21 程序化建模；包含小熊、头盔、围巾、敞篷车身、尾翼、车轮、轮圈与车灯，无第三方模型、贴图或采样。
- 可编辑源文件为 `assets/bear-racer/racer-3d.blend`，展示图为同目录 `racer-3d-preview.png`。BRM2 增加材质类型、粗糙度、金属度和细节尺度；整包 `racer.brm` 为 53,052 顶点、2,970,920 字节；优先加载的 `racer-body.brm` 为 36,924 顶点、2,067,752 字节，`racer-wheel.brm` 为 4,032 顶点、225,800 字节。单轮绕局部 X 轴滚动，左右镜像复用；分件不可用时加载整包。加载器仍兼容 BRM1。材质颜色在导出时由 Blender linear 转为 sRGB。
- `surface-detail.png` 与 `surface-normal.png`（各 1024 × 1024）由 `tools/generate_bear_racer_materials.py` 仅用 Python 标准库原创生成，无外部贴图、照片采样或授权依赖。前者 RGBA 分别存矿物颗粒、石纹、木纹、织物纤维；后者 RG 为周期高度场的中心差分斜率、B 为微遮蔽、A 为粗糙度调制，均按线性数据读取，alpha 不预乘。生成命令：`python tools/generate_bear_racer_materials.py`。
- 生成命令：`blender --background --python tools/model_bear_racer_3d.py -- --preview`。手工编辑源文件后，使用 `blender --background assets/bear-racer/racer-3d.blend --python tools/model_bear_racer_3d.py -- --export-only` 保留编辑并重新导出。
- 道路、护栏、沙丘、仙人掌、椰树、桥塔、钢缆、隧道、城市建筑、障碍和蜂蜜由 `BearRacerCourse` / `BearRacerGlRenderer` 原创程序化生成。所有新增模型和脚本作为本项目原创资产随仓库分发。
- 以下照片和离线渲染精灵继续用于标题页及 Canvas 兼容路径，保留原始来源、修改记录和许可；新增实时 3D 网格不从这些照片提取纹理。

四个关卡使用真实地点照片作为背景；上海外滩由浦东、外滩两张实景拼接为一张 16:9 背景。所有照片均来自 **Wikimedia Commons**，许可证允许商用与再创作（不含 NC / 合理使用）。下载日期统一为 **2026-12-13**。

- 下载方式：`curl -L`（自定义 User-Agent），地址为 `https://commons.wikimedia.org/wiki/Special:FilePath/<文件名>?width=3840`；原始宽度均 ≥ 3000 px。
- 后处理：用 `ffmpeg -vf crop` 裁成 16:9，输出 `3840 × 2160`，JPEG `-q:v 2`（约 90–95% 质量）。**只裁剪、未放大**，未做调色、锐化或 HDR 处理。
- 淘汰的候选已删除；最终四张原图与裁剪记录保留在 `assets/bear-racer/raw/`，便于以后重新取景。
- `地平线高度` 为从画面顶部算起的比例（0 = 顶边，1 = 底边），供游戏在该高度附近对齐道路/地面。数值由水平边缘检测 + 目视核对得到，误差约 ±0.02。

## 总览

| 最终文件 | 尺寸 | 大小 | 许可 | 地平线高度（约） |
| --- | --- | --- | --- | --- |
| `desert_source.jpg` | 3840 × 2160 | 1.3 MB | Public domain | 0.45 |
| `beach_source.jpg` | 3840 × 2160 | 2.3 MB | CC BY 4.0 | 0.67（沙滩自约 0.75 起） |
| `huajiang_source.jpg` | 3840 × 2160 | 3.3 MB | CC BY-SA 3.0 | 无常规地平线；桥面约 0.27 |
| `bund_source.jpg` | 3840 × 2160 | 2.7 MB | CC BY-SA 4.0 | 0.49 |
| `bund_composite.jpg` | 3840 × 2160 | 1.4 MB | CC BY-SA 4.0 | 0.62（拼接构图） |

---

## 1. desert_source.jpg

- **文件**：`assets/bear-racer/raw/desert_source.jpg`
- **内容说明**：美国犹他州 Little Sahara Recreation Area（小撒哈拉游憩区）的沙丘景观，黄昏光照下的沙纹、远处雪山与天空。画面上半部为天空与雪山（地标），下方约 55% 为连续沙丘，画面较低处纹理平缓，适合绘制游戏道路。无人物、文字、水印。
- **作者**：Bureau of Land Management – Utah / Bob Wick（美国土地管理局）
- **原始文件页 URL**：https://commons.wikimedia.org/wiki/File:Utah_Dunes_Landscape_-_West_Desert_District.jpg
- **直接文件 URL**：https://upload.wikimedia.org/wikipedia/commons/c/cb/Utah_Dunes_Landscape_-_West_Desert_District.jpg
- **许可证名称与链接**：Public domain（美国联邦政府机构 BLM 职务作品，无版权限制，可商用、可修改；Commons 文件页标注 Public domain）。参考：https://commons.wikimedia.org/wiki/Commons:Copyright_tags 。原始发布：https://www.flickr.com/photos/blmutah/49992112532/
- **拍摄时间**：2018-04-22
- **下载日期**：2026-12-13
- **是否裁剪/缩放**：是。原始 4000 × 2628 → 下载 3840 × 2523 → 裁掉顶部 100 px，得 3840 × 2160。仅裁剪，无放大。
- **画面尺寸**：3840 × 2160
- **地平线高度**：约 **0.45**（沙丘与山脚交界的水平线；其上方为天空与山脉，下方为沙丘，约 0.60 以下为平坦沙面）。
- **备注**：黄昏暖色调为原片光线，未额外调色；不是 HDR 合成。若游戏需要更中性的沙色，可考虑换图，但不影响构图。

## 2. beach_source.jpg

- **文件**：`assets/bear-racer/raw/beach_source.jpg`
- **内容说明**：菲律宾 Malapascua 岛的白沙滩与椰林。画面上半部为蓝天白云、椰林与海边停放的螃蟹船（地标感），下方约 25%–30% 为纯白沙滩，适合绘制游戏道路。无文字、水印、无大幅前景人物（画面左侧仅有极小的远景人物与船）。
- **作者**：Vyacheslav Argenberg
- **原始文件页 URL**：https://commons.wikimedia.org/wiki/File:Malapascua_(island),_White_sand_beach_and_coconut_palm_trees,_Philippines.jpg
- **直接文件 URL**：https://upload.wikimedia.org/wikipedia/commons/1/1c/Malapascua_%28island%29%2C_White_sand_beach_and_coconut_palm_trees%2C_Philippines.jpg
- **许可证名称与链接**：Creative Commons Attribution 4.0（CC BY 4.0，允许商用与再创作，需署名并注明修改）https://creativecommons.org/licenses/by/4.0/
- **拍摄时间**：2009-02-05
- **下载日期**：2026-12-13
- **是否裁剪/缩放**：是。原始 4000 × 2667 → 下载 3840 × 2560 → 裁掉顶部 400 px，得 3840 × 2160。仅裁剪，无放大。
- **画面尺寸**：3840 × 2160
- **地平线高度**：约 **0.67**（海平面）；约 0.75 以下为纯白沙滩，0.60–0.70 区域有螃蟹船与椰林底部。
- **备注**：为保证下方沙滩面积，裁剪去掉了画面顶部约 15% 的天空（椰林顶部被略微裁切），是正常的取景裁剪。

## 3. huajiang_source.jpg

- **文件**：`assets/bear-racer/raw/huajiang_source.jpg`
- **内容说明**：贵州花江峡谷大桥（2025 年通车的世界级高桥，青绿色桥塔与主缆）航拍，完整呈现两岸桥塔、主跨、下方花江峡谷与谷底河流，桥与峡谷都清晰可辨。无文字、水印、人物。
- **作者**：Glabb
- **原始文件页 URL**：https://commons.wikimedia.org/wiki/File:Huajiang_Canyon_Bridge2.JPG
- **直接文件 URL**：https://upload.wikimedia.org/wikipedia/commons/f/f1/Huajiang_Canyon_Bridge2.JPG
- **许可证名称与链接**：Creative Commons Attribution-ShareAlike 3.0（CC BY-SA 3.0，允许商用与再创作，需署名、注明修改并按相同协议共享衍生图）https://creativecommons.org/licenses/by-sa/3.0/
- **拍摄时间**：2025 年（Commons 分类 “Bridges in China photographed in 2025”，摄影师自述 2025 年拍摄；大桥于 2025-09-28 通车）
- **下载日期**：2026-12-13
- **是否裁剪/缩放**：是。原始 8064 × 6048 → 下载 3840 × 2880 → 裁掉顶部 200 px、底部 520 px，得 3840 × 2160。仅裁剪，无放大。
- **画面尺寸**：3840 × 2160
- **地平线高度**：**无常规地平线**（航拍俯视）。桥面水平线约在 **0.27**；桥塔顶部约 0.05–0.10；峡谷与河流自约 0.30 延伸到底部，底部 40% 为峡谷坡面，可作为绘制道路的参考区域。
- **备注**：从同系列更近景的 `Huajiang Canyon Bridge1.JPG` 与这张全景之间，选择了本张，因为只有它能同时完整呈现“桥身 + 峡谷 + 河流”，符合关卡要求。

## 4. bund_source.jpg

- **文件**：`assets/bear-racer/raw/bund_source.jpg`
- **内容说明**：上海外滩万国建筑博览群（含海关大楼钟楼、原汇丰银行大楼等）黄昏景色，视角为黄浦江对岸（浦东一侧）望向浦西外滩。建筑群位于画面上半部，下方约 50% 为黄浦江水面，水面干净连续，适合在该区域绘制游戏道路（如临江驾驶道）。画面中有一艘小型货船与极小的远景行人，无文字、水印、无大幅前景人物。
- **作者**：Ermell
- **原始文件页 URL**：https://commons.wikimedia.org/wiki/File:Shanghai_Bund-20150516-RM-173803.jpg
- **直接文件 URL**：https://upload.wikimedia.org/wikipedia/commons/2/2b/Shanghai_Bund-20150516-RM-173803.jpg
- **许可证名称与链接**：Creative Commons Attribution-ShareAlike 4.0（CC BY-SA 4.0，允许商用与再创作，需署名、注明修改并按相同协议共享衍生图）https://creativecommons.org/licenses/by-sa/4.0/
- **拍摄时间**：2015-05-16 18:03
- **下载日期**：2026-12-13
- **是否裁剪/缩放**：是。原始 4608 × 3134 → 下载 3840 × 2612 → 裁掉顶部 150 px、底部 302 px，得 3840 × 2160。仅裁剪，无放大。
- **画面尺寸**：3840 × 2160
- **地平线高度**：约 **0.49**（外滩防洪墙/江面交界的水岸线）；下方约 50% 为黄浦江水面。
- **备注**：黄昏光线偏灰金，为原片氛围，未做 HDR/饱和度处理。原计划使用的夜景照片（`Shanghai Bund at night 20260417 (2).jpg`，CC0）因画面模糊、分辨率不足而弃用；白天版 `Pudong Skyline from The Bund 20260417.jpg`（CC0）构图下方被楼群占满、不便绘制道路，同样弃用。

---


## 5. 上海外滩合成背景（bear_racer_bund.webp）

- **文件**：`assets/bear-racer/raw/bund_composite.jpg`（3840 × 2160，APK 内为 `res/drawable-nodpi/bear_racer_bund.webp`）。
- **内容说明**：为满足「一侧黄浦江 / 江对岸东方明珠，另一侧外滩万国建筑群」的关卡构图，将左侧浦东陆家嘴天际线与右侧外滩临江建筑拼成一张 16:9 背景；中间用天空/雾霾过渡，游戏道路覆盖接缝下方。
- **左侧来源**：`assets/bear-racer/raw/pudong_bund_source.jpg`，作者 Gerd Eichmann，CC BY-SA 4.0，原始文件页 https://commons.wikimedia.org/wiki/File:Shanghai-Bund-02-Pudong-Skyline-2012-gje.jpg ，经由 Wikimedia Commons；裁剪、缩放到 1920 宽面板。
- **右侧来源**：`assets/bear-racer/raw/bund_promenade_source.jpg`，作者 そらみみ (Soramimi)，CC BY-SA 4.0，原始文件页 https://commons.wikimedia.org/wiki/File:The_Bund_20150914.JPG ，经由 Wikimedia Commons；裁剪、缩放到右侧面板。
- **水面补充**：使用同目录 `bund_source.jpg` 底部的黄浦江水面纹理，作者 Ermell，CC BY-SA 4.0，文件页 https://commons.wikimedia.org/wiki/File:Shanghai_Bund-20150516-RM-173803.jpg 。
- **处理**：两侧面板分别缩放、裁剪并做地平线对齐；接缝处用天空/雾霾渐变过渡；整体做轻微黄昏调色。只用于本游戏背景，未改变摄影作品的事实内容。
- **署名**：Gerd Eichmann / Soramimi / Ermell，CC BY-SA 4.0，裁剪与拼接，经由 Wikimedia Commons。衍生合成图按 CC BY-SA 4.0 共享。

## 署名建议（游戏内“素材来源”页可直接使用）

- 沙漠：沙丘照片 © Bureau of Land Management – Utah / Bob Wick，Public domain，经由 Wikimedia Commons。
- 海滩：白沙滩照片 © Vyacheslav Argenberg，CC BY 4.0，裁剪自 Wikimedia Commons。
- 花江峡谷大桥：花江峡谷大桥照片 © Glabb，CC BY-SA 3.0，裁剪自 Wikimedia Commons。
- 上海外滩：合成背景左侧 © Gerd Eichmann，CC BY-SA 4.0；右侧 © Soramimi，CC BY-SA 4.0；水面纹理 © Ermell，CC BY-SA 4.0；均裁剪/拼接自 Wikimedia Commons。

英文版：
- Desert dunes by Bureau of Land Management – Utah / Bob Wick, Public domain, via Wikimedia Commons.
- White sand beach by Vyacheslav Argenberg, CC BY 4.0 (cropped), via Wikimedia Commons.
- Huajiang Grand Canyon Bridge by Glabb, CC BY-SA 3.0 (cropped), via Wikimedia Commons.
- The Bund composite: Pudong skyline by Gerd Eichmann (CC BY-SA 4.0), Bund promenade by Soramimi (CC BY-SA 4.0), water texture by Ermell (CC BY-SA 4.0); cropped/composited, via Wikimedia Commons.

## 注意事项

1. **CC BY-SA 3.0 / 4.0（花江、外滩）要求署名并注明修改**：本仓库中的裁剪版属于修改版本，分发时需保留上述署名与许可链接；若对这两张背景图再做实质再创作，其衍生图需以相同协议共享。游戏 APK 内使用不强制“整款游戏”开源，但背景图本身（含裁剪版）应按 CC BY-SA 署名并可追溯。
2. **Public domain（沙漠）** 与 **CC BY 4.0（海滩）** 商用无额外限制，风险最低。
3. 四张图原始宽度分别为 4000 / 4000 / 8064 / 4608 px，均满足“原始宽度 ≥ 3000 px”；最终交付统一为 3840 × 2160（16:9），与电视 4K 画面比例一致。
4. 未使用任何“非商业（NC）”“合理使用（fair use）”、带水印或需登录的素材。

## 3D 小熊与赛车

- 角色精灵 `racer.png`（1600 × 1800）和锚点 `racer_anchor.json` 由 `tools/model_bear_racer.py` 在 Blender 5.3.1 中程序化建模并渲染；不含第三方模型、贴图或采样。
- 主要部件：低趴赛车车身、四轮宽胎、尾翼、防滚架、桶形座椅、双排气、尾灯、赛车服小熊。
- 建模/渲染脚本与原始文件位于 `assets/bear-racer/raw/model/`，属于项目原创资产。
