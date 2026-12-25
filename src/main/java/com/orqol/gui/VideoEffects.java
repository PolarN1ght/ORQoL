package com.orqol.gui;

import com.orqol.OrQol;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Optional integrations. Resolve public APIs only for loaded mods, never during frame extraction. */
final class VideoEffects {
	private static final String PUNCHY = "punchy.config.PunchyConfig";
	private static final String FACE = "punchymoves.client.face.FaceSettings";
	private static final String IRIS = "net.irisshaders.iris.api.v0.IrisApi";
	private static final String ARMOR_API = "de.zannagh.armorhider.api.ArmorHiderPlayerConfigApi";
	private static final String CONTINUITY = "me.pepperbell.continuity.client.config.";
	private static final String FRAMES = "io.github.jmlambo.vframegen.VFrameGen";
	private static final SystemToast.SystemToastId ERROR = new SystemToast.SystemToastId(5000L);
	private static String lightMode = "FASTEST";

	private VideoEffects() {}

	static List<VideoEffect> installed() {
		return VideoEffect.installed(FabricLoader.getInstance()::isModLoaded);
	}

	static String hint(VideoEffect effect) {
		return switch (effect) {
			case ANIMATED -> MenuText.pick("切换后重新加载资源包", "Reloads resource packs");
			case CONNECTED -> MenuText.pick("刷新区块，不改变自发光纹理", "Rebuilds chunks. Keeps emissive textures.");
			case ARMOR -> MenuText.pick("仅切换本地盔甲隐藏效果，保留透明度", "Toggles local armor hiding. Keeps opacity.");
			case SHADERS -> MenuText.pick("沿用 Iris 中选择的光影包", "Uses the shader pack selected in Iris");
			case OUTLINE -> MenuText.pick("只切换物品描边，保留盔甲设置", "Item outlines only. Keeps armor settings.");
			default -> effect.label(MenuText.english());
		};
	}

	static void open(VideoEffect effect, Screen parent, Runnable videoOptions) {
		if (effect == VideoEffect.ANIMATED) {
			videoOptions.run();
			return;
		}
		try {
			String id = effect.id;
			if (effect == VideoEffect.SHADERS) {
				Object screen = type(IRIS).getMethod("openMainIrisScreenObj", Object.class).invoke(iris(), parent);
				if (screen instanceof Screen s) {
					Minecraft.getInstance().gui.setScreen(s);
					return;
				}
			}
			if (effect == VideoEffect.MOVES || effect == VideoEffect.FACES) {
				if ((boolean) type("punchy.client.menu.api.PunchyMenus").getMethod("open", Object.class, String.class)
					.invoke(null, parent, effect == VideoEffect.FACES ? "face" : "camera")) return;
				id = "punchy";
			}
			Object screen = type("com.terraformersmc.modmenu.ModMenu")
				.getMethod("getConfigScreen", String.class, Screen.class).invoke(null, id, parent);
			if (screen instanceof Screen s) Minecraft.getInstance().gui.setScreen(s);
			else RealmsUi.openMods(parent);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
			report(effect, error);
			if (FabricLoader.getInstance().isModLoaded("modmenu")) RealmsUi.openMods(parent);
		}
	}

	/** A missing API leaves the settings card usable but disables its switch. */
	static Boolean read(VideoEffect effect) {
		try {
			return switch (effect) {
				case MOVES -> null;
				case FIRST -> {
					// Read the stored setting even when another mod temporarily suspends animations.
					Object data = get(PUNCHY, "snapshot");
					yield data.getClass().getField("enableMod").getBoolean(data);
				}
				case FACES -> (boolean) get(FACE, "faces");
				case SHADERS -> (boolean) type(IRIS + "Config").getMethod("areShadersEnabled").invoke(irisConfig());
				case LIGHTS -> !mode(lights()).name().equals("OFF");
				case CONNECTED -> (boolean) type(CONTINUITY + "Option").getMethod("get").invoke(connected());
				case ARMOR -> !(boolean) type(ARMOR_API).getMethod("isLocalArmorHiderDisabledEffective").invoke(armor());
				default -> {
					Object config = config(effect);
					yield config.getClass().getField(flag(effect)).getBoolean(config);
				}
			};
		} catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
			OrQol.LOGGER.warn("OR+ cannot read {} switch", effect.id, error);
			return null;
		}
	}

	static void set(VideoEffect effect, boolean enabled) {
		Minecraft mc = Minecraft.getInstance();
		try {
			switch (effect) {
				case MOVES -> { return; }
				case FIRST -> {
					Object data = get(PUNCHY, "snapshot");
					data.getClass().getField("enableMod").setBoolean(data, enabled);
					type(PUNCHY).getMethod("applyAndSave", data.getClass()).invoke(null, data);
				}
				case FACES -> type(FACE).getMethod("setFaces", boolean.class).invoke(null, enabled);
				case SHADERS -> type(IRIS + "Config").getMethod("setShadersEnabledAndApply", boolean.class)
					.invoke(irisConfig(), enabled);
				case LIGHTS -> {
					Object lights = lights();
					Enum<?> old = mode(lights);
					if (!old.name().equals("OFF")) lightMode = old.name();
					Class<?> modes = old.getDeclaringClass();
					lights.getClass().getMethod("setDynamicLightsMode", modes)
						.invoke(lights, modes.getField(enabled ? lightMode : "OFF").get(null));
					save(lights);
				}
				case CONNECTED -> {
					type(CONTINUITY + "Option").getMethod("set", Object.class).invoke(connected(), enabled);
					save(instance(CONTINUITY + "ContinuityConfig", "INSTANCE"));
					if (mc.level != null && mc.levelExtractor != null) mc.levelExtractor.allChanged();
				}
				case ARMOR -> {
					Class<?> api = type(ARMOR_API);
					Object apiInstance = armor();
					Object player = api.getMethod("getLocalPlayerConfig").invoke(apiInstance);
					Object disabled = player.getClass().getField("disableArmorHider").get(player);
					disabled.getClass().getMethod("setValue", Object.class).invoke(disabled, !enabled);
					api.getMethod("clearSessionDisableOverride").invoke(apiInstance);
					api.getMethod("saveCurrent").invoke(apiInstance);
					api.getMethod("bumpConfigGeneration").invoke(apiInstance);
				}
				case FRAMES -> {
					if (Boolean.valueOf(!enabled).equals(read(effect)))
						type(FRAMES).getMethod("toggle", Minecraft.class).invoke(null, mc);
				}
				default -> {
					Object config = config(effect);
					if (effect == VideoEffect.ANIMATED && applyAnimationOption(config, enabled)) return;
					var field = config.getClass().getField(flag(effect));
					boolean old = field.getBoolean(config);
					field.setBoolean(config, enabled);
					try {
						save(config);
					} catch (ReflectiveOperationException error) {
						field.setBoolean(config, old);
						throw error;
					}
					if (effect == VideoEffect.ANIMATED) mc.reloadResourcePacks();
				}
			}
		} catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
			report(effect, error);
		}
	}

	@SuppressWarnings("unchecked")
	private static boolean applyAnimationOption(Object config, boolean enabled) throws ReflectiveOperationException {
		// Animatica's native option saves and reloads. Sodium can edit the backing flag separately,
		// so only fall back to the flag if the option would ignore an identical value.
		var option = (OptionInstance<Boolean>) config.getClass().getMethod("getAnimatedTexturesOption").invoke(config);
		if (option.get() == enabled) return false;
		option.set(enabled);
		return true;
	}

	private static void report(VideoEffect effect, Throwable error) {
		OrQol.LOGGER.warn("OR+ could not apply {} integration", effect.id, error);
		SystemToast.add(Minecraft.getInstance().gui.toastManager(), ERROR,
			Component.literal(effect.label(MenuText.english())),
			Component.literal(MenuText.pick("操作未完成，请检查模组设置", "Check the mod settings and try again.")));
	}

	private static String flag(VideoEffect effect) {
		return switch (effect) {
			case MAP -> "minimap";
			case ANIMATED -> "animatedTextures";
			case BLAST -> "modEnabled";
			case OUTLINE, FRAMES -> "enabled";
			default -> throw new IllegalArgumentException(effect.id);
		};
	}

	private static Object config(VideoEffect effect) throws ReflectiveOperationException {
		return switch (effect) {
			case MAP -> get("dev.diorama.Settings", "get");
			case ANIMATED -> instance("io.github.foundationgames.animatica.Animatica", "CONFIG");
			case BLAST -> instance("net.superkat.explosiveenhancement.ExplosiveEnhancementClient", "CONFIG");
			case OUTLINE -> get("net.hmioutline.config.OutlineConfig", "get");
			case FRAMES -> get(FRAMES, "config");
			default -> throw new IllegalArgumentException(effect.id);
		};
	}

	private static Class<?> type(String name) throws ClassNotFoundException { return Class.forName(name); }
	private static Object instance(String name, String field) throws ReflectiveOperationException {
		return type(name).getField(field).get(null);
	}
	private static Object get(String name, String method) throws ReflectiveOperationException {
		return type(name).getMethod(method).invoke(null);
	}
	private static void save(Object config) throws ReflectiveOperationException {
		config.getClass().getMethod("save").invoke(config);
	}
	private static Object iris() throws ReflectiveOperationException { return get(IRIS, "getInstance"); }
	private static Object irisConfig() throws ReflectiveOperationException {
		return type(IRIS).getMethod("getConfig").invoke(iris());
	}
	private static Object lights() throws ReflectiveOperationException {
		Object mod = instance("dev.lambdaurora.lambdynlights.LambDynLights", "INSTANCE");
		return mod.getClass().getField("config").get(mod);
	}
	private static Enum<?> mode(Object config) throws ReflectiveOperationException {
		return (Enum<?>) config.getClass().getMethod("getDynamicLightsMode").invoke(config);
	}
	private static Object connected() throws ReflectiveOperationException {
		Object config = instance(CONTINUITY + "ContinuityConfig", "INSTANCE");
		return config.getClass().getField("connectedTextures").get(config);
	}
	private static Object armor() throws ReflectiveOperationException {
		return instance("de.zannagh.armorhider.client.ArmorHiderClient", "CLIENT_CONFIG_MANAGER");
	}
}
