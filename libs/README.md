# libs/ —— 构建用依赖 jar

这些 jar **不是本项目的代码**，是 `build.gradle` 直接引用的上游产物。放进仓库只是为了让
`gradlew build` 在断网 / 镜像不可达时也能编译，版本与作者本机构建时一致。

| 文件 | 用途 | 上游 | 许可 |
|---|---|---|---|
| `fabric-api-0.165.0+26.3.jar` | 主依赖（`implementation`） | https://maven.fabricmc.net/ (net.fabricmc.fabric-api) | Apache-2.0 |
| `fabric-api-nested/*.jar`（44 个模块） | 上者的拆分模块，`fileTree` 引用 | 同上 | Apache-2.0 |
| `roughlyenoughitems-26.3.824.jar` | `compileOnly`，REI 集成编译期需要 | https://maven.shedaniel.me/ | MIT |
| `cloth-config-fabric-26.3.159.jar` | `compileOnly`，REI widget API 依赖 | 同上 | LGPL-3.0 |
| `shedaniel-math.jar` | `compileOnly`，`me.shedaniel.math`（Cloth Config 的 jar-in-jar） | 同上 | Apache-2.0 |

`build.gradle` 用 `files(...)` 直接指向这些路径，**少一个文件构建就会立刻失败**，所以删之前先改构建脚本。
这些依赖**只在编译期**存在，运行时由玩家自己安装的 Fabric API / 可选的 REI / Cloth Config 提供。
换版本时把新 jar 放进来并同步改 `build.gradle` / `gradle.properties` 即可。
