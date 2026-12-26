package com.orqol.compat.jade;

import com.orqol.blocks.MiningMaterials;
import com.orqol.blocks.OrqolGate;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import snownee.jade.api.Accessor;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.EmptyAccessor;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.config.IWailaConfig;

/** Optional Jade entry point; Fabric only loads this class when Jade itself is installed. */
public final class OrqolJadePlugin implements IWailaPlugin {
	@Override
	public void registerClient(IWailaClientRegistration registration) {
		com.orqol.OrQol.LOGGER.info("[ORQoL][jade] {} English titles", JadeTitles.count());
		for (var carrier : JadeBlockNames.CARRIERS) {
			registration.registerBlockComponent(JadeBlockNameProvider.INSTANCE, carrier);
			registration.registerBlockIcon(JadeBlockNameProvider.INSTANCE, carrier);
		}
		registration.markAsClientFeature(JadeBlockNameProvider.UID);
		registration.registerEntityComponent(JadeEntityNameProvider.INSTANCE, Entity.class);
		registration.registerEntityIcon(JadeEntityNameProvider.INSTANCE, Entity.class);
		registration.markAsClientFeature(JadeEntityNameProvider.UID);
		// Present the exact ore to all Jade providers (title, icon and harvest tool).
		// Never replace the world state, a hidden target or another plugin's selection.
		registration.addRayTraceCallback(999, (hit, accessor, original) -> {
			if (accessor != original || !(accessor instanceof BlockAccessor block)
					|| !block.getBlockState().is(Blocks.NOTE_BLOCK)) return accessor;
			var ore = MiningMaterials.noteOre(block.getBlockState());
			if (ore == null || !OrqolGate.isOriginRealms()
					|| !IWailaConfig.get().plugin().get(JadeBlockNameProvider.UID)) return accessor;
			return registration.blockAccessor().from(block).blockState(ore).build();
		});
		// CorePlugin.hideBlocks runs at -10000 and turns a hidden barrier into EmptyAccessor.
		// Run later with the original BlockAccessor still available, and only recover barriers
		// that have an actual custom/furniture item_display nearby.
		registration.addRayTraceCallback(1000,
			(hit, accessor, original) -> recoverFurniture(registration, hit, accessor, original));
	}

	public static boolean entityHintsEnabled() {
		return OrqolGate.isOriginRealms()
			&& IWailaConfig.get().plugin().get(JadeEntityNameProvider.UID);
	}

	private static Accessor<?> recoverFurniture(IWailaClientRegistration registration, HitResult hit,
			Accessor<?> accessor, Accessor<?> original) {
		if (!(original instanceof BlockAccessor block) || !block.getBlockState().is(Blocks.BARRIER)
				|| !entityHintsEnabled()) {
			return accessor;
		}
		if (!(accessor instanceof EmptyAccessor) && accessor != original) {
			return accessor;
		}
		Display.ItemDisplay anchor = JadeFurnitureNames.barrierAnchor(block.getLevel(), block.getPosition());
		if (anchor == null || anchor.isRemoved()) {
			return accessor;
		}
		return registration.entityAccessor()
			.level(block.getLevel())
			.player(block.getPlayer())
			.hit(new EntityHitResult(anchor, hit.getLocation()))
			.entity(anchor)
			.requireVerification()
			.build();
	}
}
