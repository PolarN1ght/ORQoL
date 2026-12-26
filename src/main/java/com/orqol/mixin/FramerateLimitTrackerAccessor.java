package com.orqol.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 只读原版键鼠输入时间。玩家移动、相机转向、后台自动操作都不能代替实际输入。 */
@Mixin(FramerateLimitTracker.class)
public interface FramerateLimitTrackerAccessor {
	@Accessor("latestInputTime")
	long orqol$latestInputTime();
}
