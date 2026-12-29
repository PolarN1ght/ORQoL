package com.orqol.client;

import com.google.common.collect.MapMaker;
import com.mojang.datafixers.util.Either;
import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundRecipeBookAddPacket.Entry;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;

/** Network decoding can precede the client thread applying an earlier tag update. */
public final class RecipeTagRepair {
	private static volatile WeakReference<RegistryAccess> origin = new WeakReference<>(null);
	private static final ScopedValue<List<TagKey<Item>>> MISSING = ScopedValue.newInstance();
	// Weak identity keys: abandoned packets do not retain entries. Never store packet buffers.
	private static final Map<RecipeDisplayEntry, List<TagKey<Item>>> PENDING = new MapMaker().weakKeys().makeMap();

	private RecipeTagRepair() {}

	public static void connect(RegistryAccess access, boolean enabled) {
		origin = new WeakReference<>(enabled ? access : null);
	}

	public static StreamCodec<RegistryFriendlyByteBuf, RecipeDisplayEntry> bookEntry(
			StreamCodec<RegistryFriendlyByteBuf, RecipeDisplayEntry> codec) {
		return StreamCodec.of(codec::encode, buf -> {
			if (!origin.refersTo(buf.registryAccess()) || OrqolConfig.get().safeMode) return codec.decode(buf);
			List<TagKey<Item>> missing = new ArrayList<>();
			var entry = ScopedValue.where(MISSING, missing).call(() -> codec.decode(buf));
			if (!missing.isEmpty()) PENDING.put(entry, missing);
			return entry;
		});
	}

	public static <T> StreamCodec<RegistryFriendlyByteBuf, T> wrap(
			StreamCodec<RegistryFriendlyByteBuf, T> codec, Function<HolderSet<Item>, T> fallback) {
		return StreamCodec.of(codec::encode, buf -> {
			int start = buf.readerIndex();
			try {
				return codec.decode(buf);
			} catch (NoSuchElementException missing) {
				// 26.3 named holder set = VarInt(0) and exactly one identifier.
				// Never rewind the packet, skip bytes, or reinterpret a direct list.
				int length = buf.readerIndex() - start;
				if (!MISSING.isBound() || length < 3 || buf.getByte(start) != 0) throw missing;
				var view = new FriendlyByteBuf(buf.slice(start + 1, length - 1));
				var key = TagKey.create(Registries.ITEM, view.readIdentifier());
				if (view.isReadable()) throw missing;
				MISSING.get().add(key);
				return fallback.apply(new DeferredTag(buf.registryAccess().lookupOrThrow(Registries.ITEM), key));
			}
		});
	}

	/** Called after ensureRunningOnSameThread, before the vanilla recipe book consumes the entries. */
	public static List<Entry> resolve(List<Entry> entries, RegistryAccess access) {
		if (PENDING.isEmpty()) return entries;
		var items = access.lookupOrThrow(Registries.ITEM);
		ArrayList<Entry> result = null;
		int restored = 0, unavailable = 0, affected = 0;
		TagKey<Item> first = null;
		for (int i = 0; i < entries.size(); i++) {
			Entry entry = entries.get(i);
			RecipeDisplayEntry recipe = entry.contents();
			var keys = PENDING.remove(recipe);
			if (keys == null) continue;
			boolean complete = true;
			for (var key : keys) {
				if (first == null) first = key;
				if (items.get(key).isPresent()) restored++;
				else {
					complete = false;
					unavailable++;
				}
			}
			if (complete) continue;
			affected++;
			if (result == null) result = new ArrayList<>(entries);
			// Never mark a recipe craftable on the strength of a partial ingredient list.
			var updated = new RecipeDisplayEntry(recipe.id(), recipe.display(), recipe.group(),
				recipe.category(), Optional.empty());
			result.set(i, new Entry(updated, entry.flags()));
		}
		if (first != null) {
			OrQol.LOGGER.info("[ORQoL][recipe-tags] first={} restored={} unavailable={} affected={} entries={}",
				first.location(), restored, unavailable, affected, entries.size());
		}
		return result == null ? entries : result;
	}

	// The real tag may appear after decoding. An unresolved tag has no alternatives, including
	// inside nested composite slot displays. Never register a synthetic tag in the item registry.
	private record DeferredTag(Registry<Item> items, TagKey<Item> key) implements HolderSet<Item> {
		private HolderSet<Item> current() {
			return items.get(key).<HolderSet<Item>>map(tag -> tag).orElse(HolderSet.empty());
		}

		@Override public Stream<Holder<Item>> stream() { return current().stream(); }
		@Override public Iterator<Holder<Item>> iterator() { return current().iterator(); }
		@Override public int size() { return current().size(); }
		@Override public boolean isBound() { return current().isBound(); }
		@Override public Holder<Item> get(int i) { return current().get(i); }
		@Override public boolean contains(Holder<Item> holder) { return current().contains(holder); }
		@Override public Optional<Holder<Item>> getRandomElement(RandomSource random) {
			return current().getRandomElement(random);
		}
		@Override public boolean canSerializeIn(HolderOwner<Item> owner) { return owner == items; }
		@Override public Optional<TagKey<Item>> unwrapKey() { return Optional.of(key); }
		@Override public Either<TagKey<Item>, List<Holder<Item>>> unwrap() { return Either.left(key); }
	}
}
