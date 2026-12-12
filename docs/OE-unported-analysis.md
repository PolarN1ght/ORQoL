# Origins Enhanced 未移植部分分析

对象：`起源增强26.3.jar`（Origins Enhanced 1.12.0+mc26.3，纯客户端 Fabric）与 `E:\MC\ORQoL`（OR+ 0.8.7）。
本文只分析**尚未进入 OR+** 的部分，已移植/已等价实现的（手势渲染、背饰层渲染、裁剪盒、NoteBlock/TripWire、平滑动画、补全、过场、自定义 id、社交过滤、拍卖提示音）不在此列。

---

## 0. 关键前提：`isConnected()` 是登录期握手，不是服务器地址

Origins Enhanced 的所有功能都挂在 `OriginUtil.isConnected()` 上，而这个判断来自**登录期自定义通道握手**：

```
通道: originrealms:enhanced
流程: 客户端登录时读服务端下发的 Handshake 包 → 回 HandshakeResponse(version=5)
只有握手完成，isConnected() 才为 true
```

OR+ 目前用 `OrqolGate.isOriginRealms()`（按服务器地址判断）代替，因此 OR+ 的功能**不依赖这个握手**。
但下文的三个「数据传输类」功能（位置、名牌、背饰）**必须**先实现同一个握手：不回应或版本号不对，服务端不会下发这些数据。这是它们共同的先决条件，也是最大的不确定性来源。

| 前置组件 | 作用 | 规模 |
|---|---|---|
| `NetworkHandler` | 注册 `originrealms:enhanced` 登录通道 + play 期 payload，版本 5 回应，断线重置 | ~120 行 |
| `ModPacketRegistry` / `ModPacketBuffer` / `ModPacketPayload` | 自定义二进制包编解码（inbound 0/1/4/5） | ~250 行 |
| `ItemAdapter` / `TextComponentAdapter` / `PatternTypeAdapter` | 包内 ItemStack / Component / 正则的序列化适配 | ~150 行 |

---

## 1. 位置追踪（Location Tracker）

**做什么**：服务端在 play 期下发 `UpdateLocation`（inbound id=1），客户端记录当前所在区域；`OriginStateTracker` 把它解析成 `RealmLocation` / `ChatroomLocation` / `ResourceWorldLocation` 等类型，供其他功能判断「玩家此刻在哪种场景」。

**实现构成**：`OriginStateTracker`（2.5 KB）+ `server/location/*`（5 个类，约 7 KB）+ 包处理分支。

**移植代价**：低（逻辑简单，只读状态），但**没有可见效果**——它本身不改变任何画面，只是给别的功能做上下文。

**结论**：**暂不移植**。OR+ 若要判断「在领域 / 在聊天室」，用计分板或区域名也能凑合，没必要为此背上整套登录握手。
**例外**：如果将来移植名牌或背饰槽，就必须先把它一起做了（服务端下发的 `UpdateLocation` 与它们共用同一通道）。

---

## 2. 多行名牌（Enhanced Nametag）

**做什么**：玩家的头顶名牌支持**多行**（服务端下发若干行 Component + 垂直偏移），并且当 `hideGui`（F3 隐藏 HUD）时一并隐藏。

**实现构成**：
- `EntityNametagPacket`（inbound id=4）→ `EntityMixin` 存 `NameTag`（`addLine` / `setLine` / `removeLine` / `setOffset`）；
- `EntityRendererMixin`：`extractRenderState` 里把行列表与偏移塞进 render state；`submit` 阶段逐行 `submitNameTag`，行距 **0.3105** 格；
- `ArmorStandRendererMixin.shouldShowName` + `MinecraftUtil.shouldRenderNames()` 实现「隐藏 HUD 时隐藏名牌」。

**移植代价**：中。渲染部分约 80 行（OR+ 已有 `EntityRenderStateMixin` / `AvatarRendererMixin`，注入点熟悉），真正的成本仍是**网络握手 + 包协议**。

**风险**：
1. 与 OR+ 现有 `EntityRenderStateMixin` 同目标类，需要合并逻辑避免重复注入；
2. 若服务端按客户端版本号下发不同格式，版本号必须与服务端期望一致（当前是 5），改版后可能失效；
3. 名牌文本会被 OR+ 的汉化接缝二次处理——OR+ 对 `Component` 有整体翻译，多行名牌是「服务端下发的成品 Component」，需要确认不会把玩家名字/称号翻掉。

**结论**：**可选移植**，收益明显（OR 的多行称号名牌现在只能看到单行原版样式），但必须先完成第 0 节的握手。建议顺序：握手 → 位置 → 名牌。

---

## 3. 背饰槽 UI（Back Swag Slot 的界面部分）

**做什么**：在背包界面左上角额外画一个 16×16 的背饰槽（`x=77, y=44`），带槽位底图、物品图标与 tooltip；物品数据来自 `SetBackItem`（inbound id=5）。

**现状**：OR+ 已有**渲染**部分（`BackSwagLayer` + `BackSwagPreview`），但没有**背包里的槽位 UI**，也没有服务端数据的接收通道。

**实现构成**：`InventoryScreenMixin.extractBackground`（在背包底图之后补画 18×18 槽位底）+ `AbstractContainerScreenMixin.extractSlots/extractTooltip`（画物品、hover 高亮、tooltip）。

**移植代价**：中低（约 60~80 行 UI 代码）。**真正的问题是与 OR+ 已有的背包按钮冲突**：

| 现有元素 | 位置 |
|---|---|
| OR+ OrMenuButton | `book.x() + 21, book.y()` |
| OR+ CatalogButton | `book.x() + 42, book.y()` |
| OE 背饰槽 | 背包图内 `(77, 44)`，即配方书左侧、角色预览下方 |

三者不直接重叠，但都在背包左上区域，实际效果需要目测调整（可能要把背饰槽下移或右移）。

**结论**：**建议移植**（无网络握手也能先画「空槽」？不行——没有 `SetBackItem` 就不知道背的是什么，只能显示空槽；而握手又是前置）。所以实际优先级取决于你是否愿意接受整套握手。

---

## 4. Finish Compatibility（漆面/涂装渲染）

**做什么**：OR 的「漆面」（Finish）是**把 tint 颜色编码进物品渲染层、由自定义着色器上色**的效果。开第三方光影（Iris）时，这些效果会丢失或错乱。它自己建了一套纹理图集 + 渲染管线来复刻，让漆面在光影下也能正确显示。

**实现构成**（这是整个模组里最重的一块，约 30 KB 代码 + 4 个着色器文件）：

| 组件 | 内容 |
|---|---|
| `FinishRenderHelper`（16 KB） | 从 `LayerRenderState.tintLayers` 解出 finish 标记（`green/2 + 1`、emissive 位），把方块的 UV 重写到自建图集，只在「外部管线活跃且非阴影 pass」时生效 |
| `FinishTextureCache`（14.2 KB） | 运行时把 `sprite + finishId` 烘焙进一张 1024~2048 的图集，用自建 `RenderPipeline`（`oe_finish_bake`，UNIFORM_BUFFER 传矩阵/颜色）；每帧限一次、按内容 key 复用槽位 |
| `ItemStackRenderStateAccessor` / `LayerRenderStateAccessor` | 读包裹层字段（`layers`、`activeLayerCount`、`tintLayers`、`itemTransform`） |
| 着色器 | `shaders/core/oe_finish_bake.{vsh,fsh}`、`shaders/include/oe_finish_bake.glsl`、`oe_finish_runtime.glsl` |
| `IdentifierMixin` | 纹理路径改写（把 `originsenhanced:runtime/finish_atlas` 映射进图集） |

**移植代价**：**高**。需要：跨版本稳定的 `RenderPipeline` API + 图集纹理 API + 自建 UBO + 与 Iris 的 pass 判定（`ExternalShaderPipelineUtil.isExternalPipelineActive()` / `isShadowPassActive()`）。任何一处 API 变动都会导致漆面全黑/全白或崩渲染。

**风险**：最高。它改的是**物品渲染管线的几何与材质**，一旦出错影响全服所有带漆面的物品，且很难靠 `require = 0` 兜底（不是注入失败就能悄悄关掉的问题）。

**结论**：**不移植**，除非将来专门做一个「只在本机光影下修复 finish」的最小版本（例如只在 Iris 活跃时替换 tint 颜色为近似色，不做图集烘焙）。这是另一个独立课题。

---

## 5. Cosmetic Locking（装扮防误点）

**做什么**：防止把装扮从槽位里点出去。

**代码事实**：整个反编译树里 `COSMETIC_LOCKING` **只出现在 `OriginFeature` 枚举**，没有任何 mixin 或业务代码读取它。
也就是说：**1.12.0 里这个开关是死代码**，没有实现。

**结论**：**无需移植**（没有东西可移）。

---

## 6. Hide Names（隐藏 HUD 时隐藏名牌）

**做什么**：`hideGui` 时把自定义名牌也隐藏，方便截图。

**依赖**：它判断的是 OE 自己的「自定义名牌」系统（第 2 节）；OR+ 没有那套名牌数据，原版名牌会随 F3 一并隐藏，所以现在**没有可隐藏的对象**。

**结论**：**随第 2 节一起做**；单独做没有意义。

---

## 7. 配置界面（附带差异，不算功能缺失）

Origins Enhanced 有游戏内开关界面（`FeatureScreen` / `FeatureList`，背包/暂停界面入口 + ModMenu 集成，自带 `config_button` 贴图与 toast）。
OR+ 用 `/orqol` 命令 + `config/orqol.json` 管理，功能上够用，**不建议**为了对齐去加一套完整 GUI（工作量与维护成本都不小）。若只想要一个入口，可以在 ModMenu 里挂一页开关（`YetAnotherConfigLib`/Cloth 已装，成本中等）。

---

## 8. 结论与建议路线

| 未移植项 | 收益 | 代价 | 风险 | 建议 |
|---|---|---|---|---|
| 位置追踪 | 无直接可见效果 | 低（但需握手） | 中 | 作为握手/名牌的前置一起做 |
| 多行名牌 | 高（看得到称号/多行信息） | 中 | 中 | 握手就绪后移植 |
| 背饰槽 UI | 中（背包里能看背饰） | 中低 | 中（与 OR+ 背包按钮布局协调） | 与名牌同批 |
| Finish Compatibility | 高（光影下漆面正常） | 高 | 高 | 单独课题，先不做 |
| Cosmetic Locking | 无（死代码） | — | — | 跳过 |
| Hide Names | 低（依赖名牌） | — | — | 随名牌 |
| 配置 GUI | 体验 | 中 | 低 | 可选，不急着做 |

**如果要继续推进**，正确的顺序是：

1. **先做登录握手**（`originrealms:enhanced` 通道 + `HandshakeResponse(5)`），在游戏里确认 `isConnected` 能变 true（可以先用 `/orqol` 打一行日志验证）；
2. 握手成功后按 `UpdateLocation` → `EntityNametag` → `SetBackItem` 的顺序接包；
3. 每接一个包先只写日志（不渲染），确认服务端确实在下发、字段解析正确，再上渲染；
4. 渲染层一律沿用 OR+ 现有的 render-state 模式，并给所有注入加 `require = 0`；
5. `Finish Compatibility` 单独开一个分支评估，绝不与上面几项混在一起提交。
