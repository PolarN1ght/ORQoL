# 玩家对话 / 私聊的 AI 实时翻译（3.7.3）

## 1. 它做什么

| 处理对象 | 通道 | 翻译方式 |
|---|---|---|
| 玩家聊天 `名字: 正文` | `ChatComponent#addMessage` | 先走 OR+ 词典；**词典没翻出来**才送 AI |
| 私聊 `X whispers to you: …` / `You whisper to X: …` | `addServerSystemMessage` | 同上 |
| **NPC 对话** | DialogScreen / 服务端面板 | **只走 OR+ 词典，永不送 AI**（用户 2026-12-08 定的边界） |

译文以 **`[译] …` 新起一行**，原文保留，方便对照；同一句命中本地缓存后不再请求（也不花 Token）。

## 2. 开启方式（默认关闭）

编辑 `config/orqol.json`：

```json
"chatAiEnabled": true,
"chatAiEndpoint": "https://api.deepseek.com/chat/completions",
"chatAiModel": "deepseek-chat",
"chatAiApiKey": "sk-..."
```

- 没填 Key 时**一个请求都不会发**，只在日志里提示一次。
- 端点只要是 OpenAI 兼容的 `chat/completions` 就可以（DeepSeek、自建网关都行）。

## 3. 隐私与成本

- 开启后，**玩家聊天与私聊的英文原文**会发送到上面配置的服务地址；NPC 对话不会。
- 本地缓存：`config/orqol-chat-cache.json`（最多 5000 条，命中不发请求）。
- 限速：每分钟最多 30 次请求；同一句在途时不重复发。
- 失败静默（只在 DEBUG 日志里记一行），不会刷屏也不会重试轰炸。

## 4. 实现位置

| 文件 | 作用 |
|---|---|
| `lang/ChatAi.java` | 队列、限速、缓存、HTTP、回主线程显示 |
| `mixin/ChatTranslateMixin.java` | 在 `addPlayerMessage` / `addServerSystemMessage` / `addMessage` 处接入 |
| `config/OrqolConfig.java` | `chatAiEnabled` / `chatAiEndpoint` / `chatAiModel` / `chatAiApiKey` |

关键判据：玩家聊天行的**名字必须在 Tab 玩家列表里**（`PlayerNames.isKnown`），
否则当 NPC 台词处理、交给词典——这样 NPC 对话不会被送去 AI。

## 5. 出站（中文 → 英文，3.7.4）

和入站共用 `chatAiEnabled` 一个开关；聊天框里输入中文后：

| 操作 | 效果 |
|---|---|
| **TAB** | 请求翻译并在输入框上方显示英文预览（可多行显示全，不截断） |
| **空格** | 采用预览，替换输入框内容（不发送） |
| **回车** | 你自己按，才发送 |
| 再按 TAB / 改字 | 收起预览（预览自动作废） |

预览样式仿指令补全：输入框上方、深色底、多行左对齐、底部一行提示
「空格采用 · 回车发送 · TAB 收起」。关闭开关时 TAB 保持原版行为。

## 6. 任意 OpenAI 兼容服务

`chatAiEndpoint` / `chatAiModel` / `chatAiApiKey` 不绑定 DeepSeek：
任何提供 `POST /chat/completions`、`Authorization: Bearer <key>` 的服务都能用
（DeepSeek、OpenAI、Kimi、通义、自建网关等）；换服务只改这三个字段。

## 7. 实时开关

```
/orqol chatai        → 查看状态（开/关、Key 是否配置、模型）
/orqol chatai on     → 立即开启（写回配置文件）
/orqol chatai off    → 立即关闭
```

## 8. 尚未做（按需）

- 出站翻译（你打中文 → 自动翻成英文再发），风险高，默认不做；
- 同一个人的连续消息合并、按服务器分缓存文件；
- 游戏内设置界面开关（目前改 config 或 `/orqol` 命令）。
