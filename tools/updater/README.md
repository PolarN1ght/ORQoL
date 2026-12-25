# OriginRealmsPlus 更新组件

仅供带有签名记录的整合包使用。组件检查 GitHub 最新正式版，验证签名和已安装文件，下载通过校验后在游戏正常退出时替换 ORPlus.jar。离线或校验失败时保留原版。更新日志通过版本标签读取，只作为纯文本展示。移出组件可停用自动更新。

## 独立构建

在此目录使用 JDK 25。将 Minecraft 26.3 客户端、游戏依赖库、Fabric Loader 0.20.1 和 Fabric API 各内嵌模块加入 CLASSPATH，然后执行以下命令。

    javac --release 25 -encoding UTF-8 -proc:none -d classes src/plus/*.java
    jar cf OriginRealmsPlus-Update.jar -C classes . -C resources .

使用原整合包中的 mods/ORPlus.jar 及其配套的 orplus-update/installed.update。回滚时先退出游戏，移走更新组件，备份当前文件，再成对恢复 previous.backup 和 previous.update 为上述两个文件。
