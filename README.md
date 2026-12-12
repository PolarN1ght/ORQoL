# [起源增强] OR+ Fabric 26.3

Origin Realms（英文服）的**客户端汉化 + 体验增强**模组，按 Minecraft 26.3（Fabric）从零重写。

服务器把物品名、界面文字、Boss 条、木牌、对话框全部以**英文文本**下发，语言文件与资源包对此无能为力；
本模组在客户端按词典逐组件替换，保留颜色、字体、点击与悬停事件。其余功能针对 Origin Realms 上
“客户端能修好”的交互痛点：音符盒吞掉右键、拍卖行上架、装修剔除、光影下炫彩与雕像消失等。

| 项目 | 值 |
|---|---|
| 名称 | `[起源增强] OR+ Fabric 26.3` |
| 模组 ID | `orqol`（基础包 `com.orqol`，内嵌翻译引擎 `com.linguafranca`） |
| 版本 | `8.5.5` |
| 游戏 / 加载器 | Minecraft 26.3 / Fabric Loader ≥ 0.20.1 |
| 依赖 / 环境 | Fabric API；JDK 25 运行时；仅客户端（`environment: client`），服务端无需安装 |
| 作者 / 许可 | dsh / MIT |

> 涉及服务端数据与资源包实现的功能只在判定为 OR 时生效（服务器地址含 `originrealms`，或 enhanced 握手成功）；纯界面的词典替换不分服务器。下文的「仅 OriginRealms」标签即指前者。

## 汉化

### 覆盖的界面

| 文本来源 | 做法 |
|---|---|
| 物品名、lore、tooltip | 逐组件替换，样式 / 点击 / 悬停事件原样保留 |
| 服务端自绘界面文字（说明框、折扣行、商店页） | 在 26.3 的 `ActiveTextCollector` 提交点接管组件 |
| 容器标题、侧栏说明框 | 掩码隐藏原文（保留字宽与热区）、按原基线重画中文；框体瓦片不碰 |
| 服务端 dialog（标题 / 正文 / 按钮） | 组件级替换 |
| Boss 条（`boss_bar_1/2/3` 位图字体） | 按原字体的 ascent 补偿重绘，胶囊内居中；含动态地名句式 |
| 右上角通知 / 成就弹窗（`toast_1/2`） | 同上，中文不出胶囊 |
| 世界内 2× 方块提示框（紫框） | 按字形还原行 → 翻译 → 1× 重画紫框 + 中文 + 图标 |
| 木牌 | 只换渲染层返回值（不写 `SignText`），逐行查词典 → 90px 折行 → 超 4 行整块保持英文 |
| 名牌 / 浮空字（`text_display`） | 实体显示名与文本展示组件翻译 |
| HUD 顶端横幅 | `menus/hud` 字体，不参与位置调整 |
| 附魔行 | 附魔名照词典；`+ 附魔` 统一橙色、`+ 可用槽位` 灰色 |

### 词库与查词顺序

| 词表 | 条数 | 来源 |
|---|---|---|
| `zh_overrides.json` | 9156 | OR+ 既有定论，同名键覆盖其它词源，优先级最高 |
| `vanilla-zh.tsv` | 3486 | 原版属性与物品名 |
| `lf_server.tsv` | 5815 | Lingua Franca 社区词库，**只补缺不覆盖** |
| `server-play.originrealms.com.tsv` / `orqol-zh.tsv` / `server-zh.tsv` | 67 / 198 / 234 | 分服词表、原 orqol 词典（作者授权）、服务器 / 插件文本补充 |
| `tooltip_only.txt` | 30 | 只在物品 tooltip 生效的专有名词，避免误翻同名玩家 |

查词顺序：本体词典精确命中 → 大小写不敏感 → LF 社区词库 → 本地缓存 + `#` 数字模板 → 按词组合 → 都未命中则保持英文（可选交给 AI 补翻）。

### 不翻的东西

- **玩家名**：自己、Tab 列表里的玩家、`protectedNames` 里的名字整条跳过；
- 纯命令、网址、`@提及`：整条不翻；图标行与私用区字形（服务端用码位拼出的面板、粒子文字）原样放行，绝不整串重建；
- 玩家自写内容（聊天、牌子上的自由英文）：不在词典里，保持英文。

### 聊天 AI 翻译（可选，默认关闭）

| 方向 | 行为 |
|---|---|
| 入站 | 只翻**玩家发言与私聊**（名字必须在 Tab 列表里），NPC 对话永不送 AI；译文以 `[译] …` 新起一行，原文保留 |
| 出站 | 聊天框输入中文 → `TAB` 请求英文候选 → `空格` 采用 → `回车` 发送；终点做确定性口语化收尾（去句末标点、首字母小写） |

- 端点不限 DeepSeek：任何 OpenAI 兼容的 `POST /chat/completions` + `Authorization: Bearer <key>` 都能用；没填 API Key 时**一个请求都不发**；
- 输入上限 300 字符，本地缓存 5000 条，每分钟最多 30 次请求；与汉化共用一个总开关（热键 `P` / `/orqol lang toggle`）。

## QoL 功能

### HUD

| 功能 | 说明 |
|---|---|
| 火箭靴电量 HUD | 血条 / 护甲条上方画 10 格 9×9 羽毛图标（满 / 半 / 空），按 26.3 原版行高让位；数据从物品的 `RocketFuel` 或耐久读出，失效时 `/orqol info` 会说明原因 |
| 每日连续任务提交清单 HUD | 打开 `/streaks` 提交界面时静默抄下“物品 + 已交/需要”，界面关掉后继续显示；未凑齐白色、凑齐绿色 |

### 聊天与社交

| 功能 | 说明 |
|---|---|
| 固定聊天频道 | 输入框左侧频道牌（全 / 区 / 队 / 私），点击弹出频道菜单；`/chat global\|local\|party` 切换；队伍切换被服务器拒绝时自动回滚频道 |
| 私聊固定 | 右键聊天里的人名或输入 `/msg 名字`，之后普通发言自动补 `/msg 名字 ` 前缀，直到切回公共频道 |
| 补全增强 | 输入 `@` 只提示玩家、输入 `:` 只提示表情，不再混在一起 |
| 交互请求提醒 | 有人 TP / 申请 TPA / 交易 / 加好友 / 领域或组队邀请 / @你 / 私聊你时，右上角弹成就式提示并播放提示音（2 秒去重、800ms 节流） |
| 邀请确认弹窗 | 画在所有界面之上的浮层（背包、箱子、商店、菜单、聊天都置顶，仅 ESC 暂停菜单不显示），不顶掉当前界面；点接受 / 拒绝直接发对应服务器命令；弹窗打开时按 ESC 只关弹窗 |

### 交互与方块（仅 OriginRealms）

| 功能 | 说明 |
|---|---|
| 家具上放方块 | OR 的装饰方块都是音符盒、右键会被吞掉；手持物品右键时把交互转给物品，可选给服务器补一个“我在潜行”的输入 |
| 放置即时预览 | 服务端自定义方块物品是贴了 Polymer id 的木棍，客户端无从得知放出来是什么；按物品 id 学习方块状态，本地先画出结果（未确认的猜测 5 秒回滚） |
| 快速放置 | 对着家具放方块时跳过原版 4 tick 右键冷却，按住就能连续搭 |
| 平滑破坏 | 限制自定义方块每 tick 的破坏进度，避免“碎了又回来、进度条重来” |
| 考古保护 | 目标是可疑沙砾 / 可疑沙子、或挖掉它会让上方的可疑方块随下落列塌掉时拒绝破坏（客户端不发挖掘包，服务端也不会毁掉）；潜行可强制挖掘，创造模式不受限 |
| 装饰物剔除 | 用物品模型反推紧致包围盒替代服务端给的超大实体盒，镜头外的装修不再提交 |
| 家具染色中和 | 抵消服务端写在 `firework_explosion` 里的染色，显示模型原色（默认关，`/orqol tint on` 开） |

### 拍卖与商店

| 功能 | 说明 |
|---|---|
| 快速上架 | 在拍卖界面点「+」格子（按槽位物品识别，不看坐标）→ 打开 3 行 9 列上架窗口（拖物品 + 输价格）→ 确认后把物品换到快捷栏，间隔发两次 `/auction 价格` |
| 拍卖成交提示音 | 自己的拍卖品被人买走时播放服务端自带的成交音效（在译文替换之前用英文原文匹配） |

### 渲染与光影

| 功能 | 说明 |
|---|---|
| 炫彩（finish）兼容 | 服务端用核心着色器画炫彩，Iris 开启后这些着色器被替换、整件变洋红；改用自建烘焙图集提交（资源包重载时自动作废重烘） |
| 光影下命名雕像 | 服务端把雕像做成 6 个 `player_head` 展示实体、靠核心着色器补位移与部位 UV；Iris 下整座消失。这里补回位移、用玩家模型部件绘制，并按 29 组色阶量化成石灰材质 |
| 服务端动作（手势）身体部件 | 把动作系统的 `item_display` 改画成玩家模型部件（头 / 身 / 臂 / 腿），可微调位置与缩放 |
| 背饰紧贴 | 应答 Origin Realms Enhanced 握手、接收背饰包，按原版变换把装饰贴在背后 |

### 界面与其它

| 功能 | 说明 |
|---|---|
| 背包右侧按钮 | 合成书按钮右边新增两个 20×18 按钮：服务器菜单（发 `/?`）、物品目录（发 `/catalog`）；跟随面板左移同步移动 |
| 皮肤缓存修复 | 领域界面翻页后头像变空时重取皮肤，仍失败则兜底默认皮肤 |
| 过场增强 | 戴雕刻南瓜（OR 的过场标记）时 FOV 固定 70、锁住鼠标 |
| 物品 ID 显示 | 开 F3+H 时显示 Polymer 真实 id，而不是底子物品（纸 / 烟花之星） |
| 强制无边框全屏 | 启动时关掉 26.3 的独占全屏（切窗 / 开文件夹会卡死），画质不变 |
| 未绑定按键修复 | 26.3 里任何键位为 `-1` 的绑定会让 `InputConstants.isKeyDown` 越界崩游戏，这里前置返回“未按下” |
| 安全模式 | `/orqol safe on` 关掉模组的运行时行为（保留 mod 注册与资源），用于二分排查 |
| 设置界面 | `/orqol config` 或热键 `O`：分页开关全部功能，含「AI 接口设置」页；改动即时写盘 |
| 命令宏 | 一个按键发一条服务器命令，键位在「按键绑定 → OR+」里改，命令文本可 `/orqol macro set` 改 |

### 乐谱（MIDI → 服务器乐谱编辑器）

| 功能 | 说明 |
|---|---|
| MIDI 导入 | 解析标准 MIDI → 按 8 分音符网格量化（C2–B6、1/2/6 格时值）→ 逐动作写进服务器乐谱；`auto` 按轨道名 / GM 音色自动分页签 |
| 导入核对与续传 | `verify` 重读手里乐谱与导入计划核对；`resume` 只补当前空格的缺失音，不重复已有音 |
| 游戏内文件浏览器 | `J` 键打开，左目录右文件；另有「确认导入」「续传缺失音符」「打开指定文件夹」「刷新」 |
| 导入期间输入保护 | 写入过程中吞掉鼠标点击，避免误点网格 / Clear / Sign；状态条画在当前界面之上 |

### 诊断

- `/orqol prof`：统计各渲染接缝的调用次数与耗时（正式版也能用）。
- 排障命令（`look` / `dig` / `watch` / `held` / `tooltip` / `blockstates` / `scan` / `lang dump` 等）**只在开发版注册**，发布版连 Tab 补全里都没有。

## 命令

`/orqol` 及其子命令；服务器允许客户端命令时可用（直接执行 `/orqol` 等同于 `help`）。

| 命令 | 参数 | 作用 |
|---|---|---|
| `help` | — | 帮助 |
| `info` | — | 版本、服务器判定、握手状态、方块清单、火箭靴识别结果 |
| `config` | — | 打开 OR+ 设置界面 |
| `chatai` | `on\|off\|key\|endpoint\|model <值>` | 聊天 AI 翻译开关与接口配置 |
| `hud` | `on\|off\|reset` | 火箭靴 HUD 开关 / 复位位置 |
| `streak` | `on\|off\|reset\|dump\|offset <x> <y>` | 提交清单 HUD 开关、位置、导出 |
| `backswag` | `preview on\|off` | 背后挂示例箱子，核对背饰贴合 |
| `alert` | `test <tp\|tpahere\|trade\|friend\|mention\|msg>` | 本地模拟一条申请，测试提醒与确认弹窗 |
| `macro` | `list\|on\|off\|set <名字> <指令>` | 命令宏状态与文本修改 |
| `cull` | `on\|off` | 装饰物剔除 |
| `safe` | `on\|off` | 安全模式 |
| `skins` | `on\|off` | 皮肤缓存修复 |
| `statue` | `on\|off` | 光影下命名雕像修复 |
| `interact` | `on\|off`、`instant\|fast\|smooth\|sneak [on\|off]`、`learned` | 音符盒交互与放置 / 破坏补偿；`learned` 查看已学习的方块外观 |
| `tint` | `on\|off` | 家具染色中和 |
| `finish` | `on\|off` | 炫彩兼容开关（对照用） |
| `gesture` | `offset <x> <y> <z>`、`scale <值>`、`reset` | 动作部件位置 / 缩放微调 |
| `lang` | `on\|off\|reload\|toggle` | 汉化开关 / 重载词典（热键 `P`） |
| `protect` | `on\|off` | 考古保护 |
| `prof` | — | 性能计数开关 |
| `music` | `status\|list\|stop\|verify\|resume\|menu\|tracks <文件>\|import <文件> [auto\|乐器0-14]` | 乐谱导入与核对 |

仅开发版注册（发布版连 Tab 补全都看不到）：`debug`、`look`、`dig`、`watch`、`held`、`tooltip [on|off]`、`blockstates [clear]`、`scan`、`lang dump`、`lang harvest on|off`、`hud preview on|off`、`hud offset <行> <像素>`。

## 按键绑定

全部在「选项 → 控制 → 按键绑定 → OR+」里，可自由改键。

| 功能 | 默认键 |
|---|---|
| 打开服务器导航（命令宏 `navigator`） | `N` |
| 打开动作菜单（命令宏 `gesture`） | `G` |
| 回主城（命令宏 `spawn`） | `H` |
| 领域传送（命令宏 `realm tp`） | `R` |
| 汉化开关 | `P` |
| 打开 OR+ 设置 | `O` |
| 提交清单 HUD | `Z` |
| 乐谱导入菜单 | `J` |
| 可疑方块防护、扫描 / 导出词表 | 未绑定 |

## 配置

首次启动自动生成 `config/orqol.json`（缺失的新键会补默认值并写回，避免升级后开关静默失效）。

| 文件 | 作用 |
|---|---|
| `config/orqol.json` | 全部开关与参数（`langEnabled`、`chatAi*`、`protectSuspiciousBlocks`、`customBlock*`、`commandMacros` 等） |
| `config/orqol-lang.json` | 用户自有词条，可覆盖 / 追加内置词典 |
| `config/orqol-lingua.json` + `orqol-lingua-cache/` | 翻译引擎设置（AI 端点 / 模型 / Key）与本地译文本地缓存（命中即零请求） |
| `config/orqol-music/` | MIDI 目录，`/orqol music list` 与 `J` 界面读这里 |
| `config/orqol-harvest.json` | 采集到的未翻译文本（开发版；发布版不写） |

## 构建

需要 **JDK 25**（`gradle.properties` 里 `release = 25`）；Gradle 由 wrapper 管理。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-25.0.2'   # 换成你的 JDK 25 路径
.\gradlew.bat build
# 产物：build/libs/OR+-8.5.5.jar
```

- `libs/` 已随仓库附带 Fabric API（`fabric-api-0.165.0+26.3.jar` + `libs/fabric-api-nested/` 下 44 个模块 jar），Fabric API 不需要再联网解析；
- 首次构建由 wrapper 下载 Gradle 9.8.2（需联网）。想用仓库里那份发行包离线构建：
  `tools\gradle-9.8.2\bin\gradle.bat -p . build --offline`（Loom 与 Minecraft 26.3 仍需首次联网解析或已有 Gradle 缓存）；
- 发布版打包：

```powershell
.\gradlew.bat releaseJar    # build/libs/OR+-8.5.5-release.jar
.\gradlew.bat friendPack    # build/dist/OR+_8.5.5_fabric-26.3.zip
```

`releaseJar` 把 `orqol-build.properties` 里的 `release` 改成 `true`，`com.orqol.BuildInfo` 据此**不注册**任何诊断命令；`friendPack` 把发布 jar 与 `tools/friend-readme.txt`（给玩家的安装说明）打成一个 zip。

自检任务（`gradle test` 已被禁用，用这些代替）：

| 任务 | 检查内容 |
|---|---|
| `langTest` / `commandTest` / `overlayTest` | 词典与翻译逻辑、`/orqol` 命令树（含发布版少了哪些命令）、渲染层纯逻辑 |
| `logicTest` / `blocksTest` / `bootsTest` / `musicTest` | HUD 布局、自定义方块状态、火箭靴 NBT、乐谱行解析 |
| `protocolTest` / `payloadTest` | 自定义包分帧与真实 payload 解码 |

安装：把 jar 放进 `.minecraft/mods`（Fabric 版 26.3 + Fabric Loader ≥ 0.20.1 + Fabric API）。换 jar 后必须**完整重启**游戏，F3+T 不会重读 mod。

## 关于本仓库

- **只开源源码，不分发成品 jar**。想用就自己编译：`.\gradlew.bat build`。
- 成品 jar发布在QQ群【Originrealms起源领域互助群】：721332884
- 作者不保证这里的代码与作者本机运行的版本随时同步；README 与代码不一致时，**以代码为准**。
- 这是给 Origin Realms 用的客户端 mod，不保证适配其它服务器、其它 Minecraft 版本或其它加载器；`docs/` 是开发过程的取证与坑位记录，会滞后于代码（尤其 `docs/功能对照.md` 已过时）。

## 已知限制

- 玩家自写的自由英文（聊天、木牌、名牌）不在词典里，保持英文；只有开聊天 AI 才能翻玩家发言；
- 品质标签、可染色横幅这类**贴图**不是文字；用私用区字形“画”出来的标签无法反推字母，相关行整行跳过（保持原样）；
- 木牌按 90px 折行，总行数超过 4 行整块保持英文；悬挂牌（60px）未单独适配；
- 「Origin Realms Enhanced」协议只实现了握手与背饰数据链路，服务器的其它 enhanced 数据未被使用；
- 设置界面里「邀请确认弹窗」一项当前未接线（弹窗恒开，见 `requestPopupEnabled`）；
- 部分外观修复依赖服务端资源包的实现细节（着色器、模型、字体码位），服务器大改后可能失效，可用对应 `/orqol` 开关回退。

## 致谢与许可

- 许可：**MIT**（见仓库根目录 `LICENSE` 与 `src/main/resources/fabric.mod.json`）。修改、二次分发、商用都可以，无需询问。
- 内嵌 **lingua-franca**（MIT）的翻译引擎与部分渲染层实现（`com.linguafranca`），本模组在其上接入自己的词库与界面通道。
- 词典来源：OR+ 定论译名、原 `orqol` 词典（作者授权）、Lingua Franca 社区词库、官方 `zh_cn` 比对结果；部分行为复刻自 Origins Enhanced / OR Stash 的观察结果，未使用其源代码。
