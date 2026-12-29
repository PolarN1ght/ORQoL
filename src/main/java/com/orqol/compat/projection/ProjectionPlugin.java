package com.orqol.compat.projection;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Optional integrations use exact tested bytecode layouts, without either host on the compile classpath. */
public final class ProjectionPlugin implements IMixinConfigPlugin {
	public void onLoad(String pkg) {}
	public String getRefMapperConfig() { return null; }
	public boolean shouldApplyMixin(String target,String mixin) {
		boolean bp = target.startsWith("com.buildprint.") || mixin.contains(".BpStorage");
		return FabricLoader.getInstance().getModContainer(bp?"buildprint":"litematica")
			.map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals(bp?"0.5.0+26.3":"0.29.2")).orElse(false);
	}
	public void acceptTargets(Set<String> mine,Set<String> others) {}
	public List<String> getMixins() { return null; }
	public void preApply(String name,ClassNode node,String mixin,IMixinInfo info) {}
	public void postApply(String name,ClassNode node,String mixin,IMixinInfo info) {}
}
