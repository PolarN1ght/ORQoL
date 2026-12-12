# OriginRealms 服务端资源包：解包 + 绘制手法解析

> 样本：`7bbfd1f180d73685031539788d004f518755973c.zip`（OR 2026-12-10 下发，20,118,997 字节，SHA-1 与文件名一致）
> 解包位置：`E:\MC\ORQoL\tmp-serverpack\extract-7bbfd1f1\`（24,292 个文件 / 47.7 MB）
> 字体码位表：`E:\MC\ORQoL\tmp-serverpack\extract-7bbfd1f1\or_font_map_7bbfd1f1.csv`（10,188 行）

---

## 0. 一句话结论

OR 的界面**不是**用一套 GUI 框架画出来的，而是用 Minecraft 原生的四支笔拼出来的：

| 笔 | 原生能力 | OR 怎么用 |
|---|---|---|
| **位图字体** | 每个码位贴一张图 | 把 PNG（含整块面板、物品图标、头像）注册成字形，用字距微调排版 |
| **物品模型** | 一件物品画一个模型 | 一格一个图标/面片，用 `custom_model_data` 阈值 + `condition` 叠层当图层系统 |
| **核心着色器** | 改顶点/片元 | 劫持 64×64 皮肤物品：平面头像、光线追踪半身像、进度条、传送门 |
| **图集/九宫格** | 原版 GUI 贴图 | 九宫格 popup/tooltip，原版控件换皮 |

下面按"怎么解包 → 四支笔各自怎么用 → 怎么复刻"展开，所有结论都带文件位置。

---

## 1. 解包（已验证，11.6 秒）

### 1.1 为什么普通解压工具打不开

这个 zip 是 **zip64 + 中央目录"磁盘号"写成 `0xFFFF`** 的 split/spanned 存档：

- Windows 资源管理器 / .NET `ZipFile`：`Split or spanned archives are not supported`
- Python `zipfile.read()`：`BadZipFile: File name in directory ... and header b'' differ`
- 但 `namelist()` / `getinfo()` 正常，`jar` 也正常 → **容器怪，内容完全是普通 PNG/JSON/OGG，没加密**

### 1.2 一条命令解完

```powershell
$jar = 'C:\Program Files\Java\jdk-25.0.2\bin\jar.exe'
$zip = 'C:\Users\njust\Downloads\7bbfd1f180d73685031539788d004f518755973c.zip'
$out = 'E:\MC\ORQoL\tmp-serverpack\extract-7bbfd1f1'
New-Item -ItemType Directory -Force -Path $out | Out-Null
Push-Location $out; & $jar xf $zip; Pop-Location
```

实测：11.6 s，24,292 文件，47.7 MB（压缩比 ~2.4:1，因为大量 PNG）。

只看不解：

```powershell
& $jar tf $zip | Select-String 'custom/ui/profile'
& $jar tf $zip | ForEach-Object { ($_ -split '/')[0] } | Group-Object | Sort-Object Count -Descending
```

单条目读取仍用项目里的 `tools\read_pack_entry.py`（它绕过坏掉的本地头，适合反复取一个 shader）。

### 1.3 分层规则（`pack.mcmeta`）

```json
"pack": { "description": "§6§lOrigin §f§lRealms\n§e2026-12-10 §7| §ef419a5be",
          "pack_format": 84, "min_format": 84, "max_format": 104 },
"overlays": { "entries": [
  { "directory": "overlay_26_2", "min_format": 88,  "max_format": 88  },
  { "directory": "overlay_26_3", "min_format": 97,  "max_format": 104 },
  { "directory": "overlay_26_4", "min_format": 104, "max_format": 104 } ] }
```

- 26.3 客户端（format 97–104）实际生效 = **base + `overlay_26_3`**；format 104 时 `overlay_26_4` 再压一层（7 个 shader、`text.fsh/text.vsh`、`wikirenderer`）。
- 学东西时**先看 base，再看 overlay**：`overlay_26_3` 里只有 23 个文件，但 `entity.vsh/fsh`、`text.*` 全在里面——着色器相关的真相在 overlay 里。
- `filter.block` 屏蔽了 `optifine/cem/{armor_stand,zombie,slime,wolf}.*`：包内带了 OptiFine CEM 模型，但原版客户端不吃。

### 1.4 目录地图

| 路径 | 规模 | 是什么 |
|---|---|---|
| `assets/minecraft/models/custom/` | 11,221 个 json（全树 11,393） | 全部自定义模型，见 §3 |
| `assets/minecraft/textures/` | 9,542 张 | 贴图（P 调色板 7,409 / RGBA 421） |
| `assets/minecraft/font/` | 53 个 json | 字体定义 = 界面面板/图标，见 §2 |
| `assets/minecraft/items/` | 79 个 json | 1.21.4+ 物品定义（`range_dispatch`/`composite`），见 §3 |
| `assets/minecraft/textures/gui/sprites/` | — | 原版 GUI 换皮（boss 条、容器、tooltip、popup） |
| `assets/minecraft/shaders/` | 38 个文件 | 核心着色器 + include，见 §5 |
| `assets/minecraft/sounds/` + `sounds.json` | 491 个 ogg | 界面/环境音 |
| `assets/originrealms/` | 1,030 贴图 / 898 模型 | OR 自己的方块/实体命名空间 |
| `assets/generated/` | 250 模型 / 174 贴图 | 程序生成的物品模型 |
| `assets/optifine/cem/` | 28 个 | OptiFine 自定义实体模型（被 filter 挡掉） |

两套 UI 根目录别混：`custom/ui/...`（物品模型引用）和 `custom_ui/...`（`items.json` 图集引用，字体也大量用它）。

---

## 2. 画笔一：位图字体 = 精灵/面板绘制器

Minecraft 的 `font` 定义支持三种 provider：`bitmap`（贴图切格子）、`space`（只给字宽，不画）、`reference`（引用另一个字体）。

### 2.1 `space` 字体：不可见光标

`assets/minecraft/font/space.json` 只有一张字宽表：

```json
{"providers":[{"type":"space","advances":{
  "":1,"":2,"":4,"":8,"":16,"":32,"":64,"":128,
  "":-1,"":-2,"":-4,"":-8,"":-16,"":-32,"":-64,"":-128}}]}
```

16 个私用区码位 = 1/2/4/…/128 像素的正负空走。**排版靠它做像素级对齐**，界面里的"留白"和"右对齐"全是这些字符。

### 2.2 `default_base`：每张 PNG 一个字

`assets/minecraft/font/default.json` 只有 2 个 bitmap + 1 个 `reference: default_base`。真正的宝库是 `default_base.json`：

- **1,045 个 bitmap provider，895 张不同贴图，1,823 个字形**
- 绝大多数 provider 是"1 行 1 字"：`file: item/diamond_helmet.png`、`ascent: 8`、`height: 8`
- 目录分布：`custom_ui/` 254、`custom_ui/dialogue/` 239、`item/` 56、`custom_ui/markets/` 48、`custom_ui/transport_menu/` 29 …

含义：**任意 16×16 贴图都能当一个字打出来**。`height: 8` 是字体像素，GUI scale 2 时正好 16 屏幕像素，所以工具提示/聊天/HUD 里能直接嵌物品图标、NPC 头像、货币标志。

> 码位 → 贴图的完整映射已导出到 `or_font_map_7bbfd1f1.csv`，可直接 `=VLOOKUP("U+E0A1", ...)`。

### 2.3 同一张图注册 100+ 次：拿 ascent 当纵坐标

`boss_bar_1.json` 有 **142 个 bitmap provider**，其中 135 个只有 1 个字，`ascent` 从 **-7 到 10** 取 8 个不同值，贴图是 `custom_ui/role_visitor.png` 这类角色小图标。

同一张图，provider 换一个 `ascent`，画出来就上移/下移 N 像素。于是服务器**用"选码位"代替"设置坐标"**——想放到第 3 行就发对应区间的字符。`height` 同理（`tooltip_line1_offset` 用 `height: 4` 的 `ascii_offset.png` 做半高/半像素效果，`hover.json` 更极端，`height: 2`）。

`journal_r0` 更典型：`ascent: -129` 的 `ascii.png`，加一个 `ascent: -128`、8 列 × 15 行的 `custom_ui/fragment_icons.png`（码位 `U+AF00..AF77`），一屏面板就是若干张这样的"多 provider 字体"。

**这就是 OR 的 UI 布局系统**：面板 = 字体，控件 = 字形，坐标 = ascent/space，层级 = 字体叠加顺序。

---

## 3. 画笔二：物品模型 = 图标/图层/布局

### 3.1 `custom_model_data` 当"型号总线"

`assets/minecraft/items/player_head.json` 是 1.21.4+ 的 `range_dispatch`：按 `custom_model_data` 阈值挑模型，每个 `special` 条目同时给 `base`（管 `display` 变换）和 `model: {type: player_head}`（管真实渲染）：

```json
{"type":"special","base":"custom/ui/avatar",
 "model":{"type":"player_head"},
 "transformation":{"translation":[0.5,0,0.5]}}
```

`assets/originrealms/items/badge.json` 更夸张：**331 个阈值**（8280…8636）对应每个成就徽章的完成/未完成两套模型，外面再用 `composite` 叠 16 个 `condition`：

```json
{"type":"condition","property":"custom_model_data","index":2,
 "on_true":{"type":"model","model":"custom/ui/slot_overlays/online"}}
```

→ **一个数字 = 一张图；一个 index 位 = 一个图层开关**。槽位上的"在线/AFK/队长/奖杯/锁/勾"全走这 16 个 overlay，不占额外槽位。

### 3.2 `display.gui` 当布局坐标

UI 图标统一用 `item/generated` + 16×16 贴图，位置全靠 `display.gui`：

```json
// models/custom/ui/back_button.json
{"parent":"item/generated","textures":{"layer0":"custom/ui/back_button"}}
```

`gui` 里 `translation`（像素）、`scale`、`rotation` 三个量就是"把这张图钉在界面的哪一格"。极端例子：

| 模型 | gui scale | gui translation | 用途 |
|---|---|---|---|
| `custom/ui/large_player_head` | 5.0 | `[-36, 33, 0]` | 大号头像展示 |
| `custom/ui/avatar` | 1.75 | `[0, 7, -80]` | 14×14 平面头像（§5.2） |
| `custom/ui/portrait` | 3.0 | `[30, -75, -80]`，`rotation [0,180,0]` | 光线追踪半身像（§5.3） |
| `custom/ui/avatar_4 / _-1 / _-3` | 1.75 | y = 11 / 6 / 4 | 同头像的 4 档纵向微调 |

### 3.3 单面片模型：槽位叠加图标

`models/custom/ui/slot_overlays/online.json` 只有一个 1×1 的 element，贴在 `z=24`（槽位前方），UV 只取图集里的一小块：

```json
{"elements":[{"from":[13,13,24],"to":[17,17,24],"shade":false,
  "faces":{"south":{"uv":[2,0,2.5,8],"texture":"#overlay"}}}],
 "gui_light":"front","textures":{"overlay":"custom/ui/slot_overlays"}}
```

好处：`custom/ui/slot_overlays.png` 是一张 128×8 = 16 格 8×8 的横条图集，UV 决定显示哪块角标。和 §3.1 的 `condition` 配合，就是"同一格物品上叠 1px 角标"。

### 3.4 静态 3D：家具/装饰

`models/custom/furniture/` 1,759 个 Blockbench 模型（`bar_stool.json` 等），带完整 `display`（`gui`/`ground`/`fixed`/`thirdperson_*`）与 `elements`。这些是**真实 3D 模型**，服务器用 `item_display`/`armor_stand` 摆出来的家具、装饰、雕像部件都走这里。

模型总量分布：`entities` 2,835 / `cosmetics` 1,945 / `furniture` 1,759 / `misc_items` 1,106 / `generated` 1,082 / `custom_gear` 677 / `ui` 604 …

---

## 4. 画笔三：图集与九宫格

`assets/minecraft/atlases/items.json` 用了四种 source：

| source | 作用 | 例子 |
|---|---|---|
| `directory` + `prefix` | 整目录进图集 | `custom/` → `text_signs/` |
| `unstitch` | 把一张大图按 region 切回独立 sprite | `custom_ui/toasts.png` 竖排 6 张 toast，`divisor_y:6` 一张切成 6 个 |
| `paletted_permutations` | 同一批 trim 贴图换调色板出 N 套 | 14 种颜色 × 铂金/暗影/灵体/剧毒/重力 |
| `single` | 把方块贴图注册成 `block_as_item/*` 物品图标 | 混凝土砖、蜡烛、睡莲… |

九宫格只用了 5 张（`*.png.mcmeta` 里 `gui.scaling`），但张张是要害：

```json
// textures/gui/sprites/popup/background.png.mcmeta  (236×34)
{"gui":{"scaling":{"type":"nine_slice","border":6,"width":236,"height":34}}}
// textures/gui/sprites/tooltip/background.png.mcmeta (100×100)
{"gui":{"scaling":{"type":"nine_slice","border":9,"width":100,"height":100}}}
```

**popup 背景 236×34、border 6**：这就是官方弹窗的底图，拉伸式九宫格，不是手绘矩形。其余 1,196 个 `.mcmeta` 基本是动画帧定义。

---

## 5. 画笔四：核心着色器 = 特效层

### 5.1 劫持条件（`overlay_26_3/.../entity.vsh`）

```glsl
if (textureSize(Sampler0, 0).x == 64) {
    if (ProjMat[2][3] == 0.0 && Position.z < -100. && Light0_Direction.x < 0.0) {
        vec2 corner; bool portrait;
        if (!rigPortraitCorner(UV0, Normal, corner, portrait)) { pos = vec3(0); }
        else {
            portraitColor = vec3(2);
            modifiedUV = corner;
            if (portrait) {  // 半身像：把几何改写成屏幕空间四边形
                pos.xy = corner * (2. / vec2(ProjMat[0][0], -ProjMat[1][1]));
                pos = round(pos);
                portraitColor = portraitExtractColor();
            }
        }
    }
    ...
}
```

四个门：**64×64 皮肤贴图** + **GUI 正交投影**（`ProjMat[2][3]==0`）+ **顶点被推到 GUI 深处**（`display.gui` 的 z=-80，按 scale 1.75/3 换算后越过 -100；这条链是按数值推断，未实机单步验证）+ **GUI 光照方向**。满足就进"假 GUI 物品"通道，普通物品完全不受影响。

`rigPortraitCorner()` 再按 UV 分两档：

```glsl
vec2 px = headUV * 64.;
portrait = px.x < 20.;
corner   = (px - vec2(portrait ? 8. : 24., 8.)) / 8.;
return px.x <= 32. && round(normal.z) == -1.;
```

即：只认头颅正面，UV 左半 → `portrait=true`，右半 → `portrait=false`。模型侧两套 `display.gui` 正好对上这两种输出：

- `custom/ui/avatar*`：不旋转、**scale 1.75**（8 格头面 × 1.75 = 14，正好等于 `AVATAR_SIZE`），z=-80；
- `custom/ui/portrait`：旋转 180°、scale 3、z=-80，并把四角改写成 104×86 的屏幕四边形。

> 说明：UV 档位与两套 JSON 的对应是**按 8×1.75=14 反推**的，没有实机单步验证；要确认只需做一次对照包（把 avatar 的 scale 改成 3，看输出变成 14px 还是半身像）。

### 5.2 平面头像（`avatar.glsl`，14×14）

片元侧：

```glsl
ivec2 headPixel = ivec2(round(texCoord0 * 8.  - .5));   // 8×8 皮肤面
ivec2 truePixel = ivec2(round(texCoord0 * 14. - .5));   // 14×14 输出
fragColor = avatarRender(headPixel, truePixel, true);
```

`AVATAR_SIZE 14`，`avatar_vars.glsl` 把调色全参数化：

| 参数 | 值 | 效果 |
|---|---|---|
| `AVATAR_BASE_HUE/SAT/LIGHT` | 0 / -8% / -12% | 整体压暗去饱和 |
| `AVATAR_OVERLAY_COLOR` | `(227,199,140)` @30% | 暖色柔光（soft-light）统一氛围 |
| `AVATAR_SHADOW_*` | S -12 / L -36 | 最底行压暗，做"接地"阴影 |
| `AVATAR_OUTLINE_COLOR` | 白 @100% | 边框 1px 描白 |
| `AVATAR_DISABLED_CURVE_A/B` | 控制点 | 禁用态再过一条三次样条曲线 |

采样先读帽子层 `pixel + ivec2(40, 8)`，透明再混底层 `pixel + 8`，然后把半透明压成不透明——**两层皮肤合成为一张平面头**。这套 14×14 头像就是图 3 里那一排。

### 5.3 光线追踪半身像（`portrait.glsl`，104×86）

同一个片元着色器里直接对 6 个盒子（头/身/双臂）做 ray-box 求交，用皮肤的 12 面 UV 表采样：

```glsl
const vec4 headUV[12] = vec4[](vec4(0,16,8,8), vec4(24,16,16,8), ...);
box(it, origin, direction, mat3(1), vec3(0,16,0), vec3(4,4,4)+inflate, headUV, 1);
```

- `inflate` 做两遍：外扩 0.25 的第二遍描边
- `portraitExtractColor()` 从皮肤取主色（32 桶直方图 + 频率/饱和度/亮度打分，跳过灰/肤色），做背景渐变
- 光照 `sqrt(0.3 + 0.7*max(N·L,0))`，最后柔光叠一层暖色渐变

**整张 3D 半身像没有几何、没有实体，就是一个 GUI 四边形跑片元着色器。** 交互式角色预览可以直接抄。

### 5.4 文字着色器：颜色通道当操作码（`originrealms_text.glsl`）

`text.vsh` 读每个字形的 `Color`，把特定 RGB 当命令：

| Color | 行为 |
|---|---|
| `y == 254/255` | 进度条：`barProgress = z`，调色板 255/254/253/252 = 黄绿/红/深红/紫 |
| 传送门/加载/断线封面 | 改 UV/位置，铺满整屏画一张图 |
| `(1,253,1)` / `(1,252,1)` | 闪烁/抖动特效 |
| 音符方块 | 按 `GameTime` 相位算 HSV 走色 + 竖条发光 |
| 全屏图 | `texelFetch(Sampler0, ivec2(0,239))` 取图内坐标，顶点重排 |

配套 `space` 字体做像素定位。**协议层零新增字段**：服务器只要发彩色文字，客户端着色器把颜色解释成动画。

### 5.5 其它

- `rig.glsl` / `rig_vars.glsl`：雕像的 6 部件位移补偿、UV 重映射、石灰调色（已有专文 `docs\雕像材质标定.md`）
- `finishes.glsl` / `finish_atlas.glsl` / `finish_phantom.glsl`：材质"finish"重着色
- `originrealms_vertex_id.glsl`：`gl_VertexID` 的兼容层（部分版本 draw 带 base vertex）

---

## 6. 怎么"学"：四条可执行路线

### 路线 A：静态读（最快，不用开游戏）

1. 先定位 UI 元素在哪个根：`custom/ui/`（模型）还是 `custom_ui/`（图集/字体贴图）。
2. 模型 → `items/<物品>.json` 找 `custom_model_data` 阈值 → 对应 `models/...` → `textures/...`。
3. 字形 → 查 `or_font_map_7bbfd1f1.csv`，按贴图名反查码位与 ascent。
4. 着色器 → `grep` 判断条件（`textureSize` / `ProjMat` / `Position.z`），顺着 `#moj_import` 读 include。

### 路线 B：对照实验（改一张图看变化）

做成客户端覆盖包（**不要改 downloads 缓存**，会被下次下载覆盖）：

```
my_patch/pack.mcmeta           {"pack":{"pack_format":84,"description":"test"}}
my_patch/assets/minecraft/textures/custom/ui/tick_button.png   ← 改成纯红
```

放进 `resourcepacks/`，游戏内 `F3+T` 重载，放在服务器包**之上**。一次只改一个文件，验证"这个像素到底是谁画的"。

### 路线 C：反推某个界面（推荐流程）

截一张图 → 量像素坐标 → 按坐标找 `display.gui.translation` / 字体 `space` 值 → 找到模型/字形 → 得到贴图与着色器入口 → 记进表。OR 的 UI 是网格化的，同一套 `[x,y] → 模型` 关系在多个界面复用。

### 路线 D：对着着色器写等价 Java 渲染

拿常量表（`avatar_vars.glsl`）直接翻译成 Java：HSL 调整、soft-light、底部阴影、白色描边都是纯算术，不依赖 GL。ORQoL 的 `render/` 层已经这么干过雕像和头像烘焙。

---

## 7. 对 ORQoL 的直接结论

1. **头像**：14×14，采样帽子层叠底层 → HSL(0,-8%,-12%) → 暖色 soft-light(227,199,140,30%) → 底行压暗 → 1px 白描边；禁用态走三次样条曲线。常量全在 `avatar_vars.glsl`，可直接照抄。现有的 24×24 占位格若要贴官方观感，按 14×14 内容 + 居中留边做。
2. **弹窗**：官方 `textures/gui/sprites/popup/background.png` 是 **236×34 九宫格 border 6**，`tooltip/background.png` 是 100×100 border 9。与其手绘 300×120 三层矩形，不如直接用这两张九宫格拉伸出目标尺寸，边缘像素天然对齐官方。
3. **按钮**：`custom/ui/back_button.png`、`next_button.png`、`tick_button.png`、`filter_button.png` 都是 16×16 `item/generated`，官方素材已在本机（解包目录 §1.4）。
4. **在线状态点**：`custom/ui/profile/online_status.png` 16×16 是现成占位；官方做法是 `slot_overlays/online` 单面片 + `condition` 叠层，若要 1:1 复刻需按槽位坐标系换算。
5. **不要试图用运行时翻译/字体去"画"图片**：OR 的图片走贴图，文字走字体，两者不混。改图只能做覆盖包（与 §12.3 口径一致）。

---

## 8. 坑与合规

- **包体不受版权许可分发**：可以自己解包研究、做覆盖包自用；整包转发/二次发布违反 OR ToS。
- **改缓存无效**：`versions\OriginRealms\downloads\...` 里的文件会被下次登录覆盖，且 `log.json` 记 hash，对不上会重下。
- **overlay 优先级**：客户端按 `pack_format` 选层，改 base 里的 shader 在 26.3 上可能被 `overlay_26_3` 盖掉——改之前先确认目标文件在哪层。
- **`jar xf` 解出来的树不含 `pack.png`/`pack.mcmeta` 之外的元信息**，想要"能双击打开"的普通 zip，用 `jar cf` 重打包即可（内容不变，容器变标准）。
- **`.mcmeta` 只有 5 张九宫格**，其余 1,196 张是动画；别看到 `.mcmeta` 就以为是九宫格。

---

## 9. 附录：命令速查

```powershell
$jar = 'C:\Program Files\Java\jdk-25.0.2\bin\jar.exe'

# 列条目
& $jar tf <zip> | Select-String 'font/'

# 解全部（在目标目录里执行）
Push-Location <dir>; & $jar xf <zip>; Pop-Location

# 取单个文件（项目工具，绕过坏 zip 头）
$py = 'C:\Users\njust\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe'
& $py E:\MC\ORQoL\tools\read_pack_entry.py <pack> assets/minecraft/shaders/include/avatar.glsl

# 统计某命名空间贴图尺寸
& $py -c "from PIL import Image; import glob; ..."
```

## 10. 本次产出

| 文件 | 说明 |
|---|---|
| `tmp-serverpack\extract-7bbfd1f1\` | 完整解包树（24,292 文件） |
| `tmp-serverpack\extract-7bbfd1f1\or_font_map_7bbfd1f1.csv` | 53 个字体 / 10,188 条"码位 → 贴图/ascent"映射 |

---

*本文基于 2026-12-10 下发的 `7bbfd1f1…` 包；服务器换包后路径与常量以新包为准（`downloads\log.json` 里能看到新 hash 与 URL）。*
