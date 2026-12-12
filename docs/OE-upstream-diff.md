# Origins Enhanced 上游版本差异记录

## 1.12.0 → 1.12.2（2026-12-05 核对）

只改了两个文件：

1. **`core/util/finish/FinishTextureCache.java`（已移植）**
   - 弃用 `MappableRingBuffer`（`currentBuffer()` 会等 GPU fence，在 26.3 + Iris 的实体/物品提交期等 fence 会抛
     `Cannot wait on a fence for the current submit`，1.12.0 因此一渲染带漆面的展示框就崩）；
   - 改用 `DynamicGpuDataStorageMapped<BakeInfo>` + `writeData(...)`，帧首 `endFrame()`；
   - OR+ 1.0.6 自己做过「普通 uniform 缓冲 + writeToBuffer」的等价修复，1.0.7 起改成与上游一致的
     `DynamicGpuDataStorageMapped`，两者都不涉及 fence。
2. **`core/mixin/client/gui/screens/PauseScreenMixin.java`（未移植）**
   - 配置按钮的位置从固定坐标改为贴在「选项」按钮左侧（`options.getX() - 24, options.getY()`）；
   - OR+ 没有游戏内配置界面（用 `/orqol` 命令 + `config/orqol.json`），所以这条不适用；
   - 如果以后给 OR+ 做配置 GUI，可以照这个思路定位按钮。
