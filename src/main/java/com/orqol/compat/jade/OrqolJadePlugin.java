package com.orqol.compat.jade;

import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TwistingVinesBlock;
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
		registration.registerBlockComponent(JadeBlockNameProvider.INSTANCE, NoteBlock.class);
		registration.registerBlockComponent(JadeBlockNameProvider.INSTANCE, TripWireBlock.class);
		registration.registerBlockComponent(JadeBlockNameProvider.INSTANCE, TwistingVinesBlock.class);
		registration.registerBlockIcon(JadeBlockNameProvider.INSTANCE, NoteBlock.class);
		registration.registerBlockIcon(JadeBlockNameProvider.INSTANCE, TripWireBlock.class);
		registration.registerBlockIcon(JadeBlockNameProvider.INSTANCE, TwistingVinesBlock.class);
		registration.markAsClientFeature(JadeBlockNameProvider.UID);
		registration.registerEntityComponent(JadeEntityNameProvider.INSTANCE, Entity.class);
		registration.registerEntityIcon(JadeEntityNameProvider.INSTANCE, Entity.class);
		registration.markAsClientFeature(JadeEntityNameProvider.UID);
		// CorePlugin.hideBlocks runs at -10000 and turns a hidden barrier into EmptyAccessor.
		// Run later with the original BlockAccessor still available, and only recover barriers
		// that have an actual custom/furniture item_display nearby.
		registration.addRayTraceCallback(1000,
			(hit, accessor, original) -> recoverFurniture(registration, hit, accessor, original));
	}

	public static boolean entityHintsEnabled() {
		return com.orqol.blocks.OrqolGate.isOriginRealms()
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
