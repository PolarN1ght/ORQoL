【起源增强】OR+ Fabric 26.3 —— Origin Realms 客户端汉化与体验补全

适用版本：Minecraft 26.3（Fabric），Origin Realms 服务器
本包只包含一个 mod 文件：OR+_${version}_fabric-26.3.jar

一、安装
1. 确认你用的是 Fabric 版 26.3，并且已经装好 Fabric API。
2. 把 OR+_${version}_fabric-26.3.jar 放进 .minecraft/mods 文件夹。
3. 启动游戏，进入 Origin Realms。

第一次进服时会自动生成 config/orqol.json（个人设置），不需要手动创建。

二、它会做什么
- 汉化：服务器界面、物品名、附魔、任务、对话等英文文本自动替换为中文。
- 飞行靴 HUD：把翼靴剩余燃料画在血条和护甲旁边（血量、护甲同一行）。
- 自定义方块交互：家具一类的音符盒方块可以正常右键放置方块。
  放下一个自定义方块后，mod 会自己记住它的外观（第一次放下可能有一帧延迟，之后就即时了）；
  用 /orqol interact learned 可以看已经学会了哪些。
- REI 集成（装了 REI 才会生效）：能搜到服务器的自定义物品；合成表靠观察学习 —— 在合成台摆一次配方，
  REI 里就能查到（服务器不发配方数据，所以只能这样学）。
- 考古保护：拿铲子时不会误挖可疑沙砾/沙子。
- 家具染色中和：可选，避免服务端染色盖住模型原色。
  主城的 13 个错误染色展示位已经内置在 mod 里（随包分发，不需要你自己记录）；
  其他地方想免染色，站过去用 /orqol tint pin 记录即可。

三、常用指令（服务器允许客户端指令时可用）
  /orqol            查看 HUD 状态
  /orqol hud on|off|reset     开关飞行靴 HUD / 复位位置
  /orqol lang on|off|reload   开关汉化 / 重新读取词典
  /orqol macro list           查看快捷指令宏
  /orqol macro set <名字> <指令>  自定义快捷指令
  /orqol interact on|off      自定义方块交互总开关
  /orqol tint on|off          家具染色中和
  /orqol protect on|off       考古保护
  /orqol cull on|off          装饰物剔除（装饰消失就关掉）

四、说明
- 这个包是分享用的正式版，界面调试类指令已经移除，不用担心误触把日志刷爆。
- 汉化词典随 jar 内置；如果你想给某个译名提意见，把物品名告诉我就行。
- 与其他客户端 mod 一般无冲突；如遇到界面错位，先试 /orqol lang off 确认是不是本 mod 引起。
