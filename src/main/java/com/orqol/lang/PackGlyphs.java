package com.orqol.lang;

import com.mojang.blaze3d.platform.NativeImage;
import com.orqol.blocks.OrqolGate;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipInputStream;

/** Translate quest text and five explicitly selected help sprites. Other labels stay original. */
public final class PackGlyphs {
	private PackGlyphs() {}
	private static final String QUEST_PATH = "minecraft:custom_ui/quest_descriptions/";
	private static final Set<String> PHOTO = Set.of("minecraft:custom_ui/boss_bar/photo_booth_keys_1.png",
		"minecraft:custom_ui/boss_bar/photo_booth_keys_2.png");
	private static final Set<String> GUIDE = Set.of("minecraft:custom_ui/realm_preset_select_hud/realm_guide_1.png",
		"minecraft:custom_ui/realm_preset_select_hud/realm_guide_2.png");
	private static final String HINT = "minecraft:custom_ui/hints/hint_bg.png";
	private record Label(long crc, int width, int height, int x, int y, int w, int h, int bg, int fg, String text, String align) {}
	private static final Map<String,List<Label>> LABELS = readLabels();
	private static volatile Map<Integer,byte[]> font;

	private static Map<String,List<Label>> readLabels() {
		Map<String,List<Label>> result = new HashMap<>();
		try (var in = PackGlyphs.class.getResourceAsStream("/assets/orqol/lang/pack-labels.txt")) {
			if (in == null) return Map.of();
			var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			for (String line; (line = reader.readLine()) != null;) {
				if (line.isBlank() || line.startsWith("#")) continue;
				String[] f = line.split("\t", -1);
				if (f.length != 11 && f.length != 12) continue;
				boolean plain = f[0].startsWith(QUEST_PATH) || GUIDE.contains(f[0]);
				if (plain ? !f[8].equals("00000000") : !PHOTO.contains(f[0]) && !HINT.equals(f[0])) continue;
				Label l = new Label(Long.parseLong(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]),
					Integer.parseInt(f[4]), Integer.parseInt(f[5]), Integer.parseInt(f[6]), Integer.parseInt(f[7]),
					Integer.parseUnsignedInt(f[8], 16), Integer.parseUnsignedInt(f[9], 16), f[10], f.length == 12 ? f[11] : "center");
				if (l.x < 0 || l.y < 0 || l.w < 1 || l.h < 1 || l.x + l.w > l.width || l.y + l.h > l.height)
					throw new IOException("Label outside glyph: " + f[0]);
				if (PHOTO.contains(f[0]) && l.y < l.height / 2 && l.y + l.h > l.height / 2)
					throw new IOException("Text spans two font cells: " + f[0]);
				result.computeIfAbsent(f[0], k -> new ArrayList<>()).add(l);
			}
		} catch (IOException | RuntimeException ex) {
			return Map.of();
		}
		return result;
	}

	// Use Minecraft's own Unifont. Read it once, retaining just the characters used here.
	static Map<Integer,byte[]> readFont(InputStream in) throws IOException {
		Set<Integer> needed = new HashSet<>();
		for (var list : LABELS.values()) for (Label l : list) l.text.codePoints().forEach(needed::add);
		Map<Integer,byte[]> result = new HashMap<>();
		try (ZipInputStream zip = new ZipInputStream(in)) {
			for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				if (!entry.getName().endsWith(".hex")) continue;
				var reader = new BufferedReader(new InputStreamReader(zip, StandardCharsets.US_ASCII));
				for (String line; !needed.isEmpty() && (line = reader.readLine()) != null;) {
					int sep = line.indexOf(':');
					if (sep < 4 || sep > 6) continue;
					int cp = Integer.parseInt(line, 0, sep, 16);
					if (!needed.remove(cp)) continue;
					byte[] bits = java.util.HexFormat.of().parseHex(line, sep + 1, line.length());
					if (bits.length == 16 || bits.length == 32) result.put(cp, bits);
				}
			}
		}
		return Map.copyOf(result);
	}

	private static synchronized Map<Integer,byte[]> loadFont(ResourceManager resources) throws IOException {
		if (font == null) font = readFont(resources.open(Identifier.withDefaultNamespace("font/unifont.zip")));
		return font;
	}

	// On initial connection the server pack can load before Minecraft.getConnection()
	// exists. Verify an OR-only resource from the actual server pack in that phase.
	public static boolean isServerUi(ResourceManager resources) {
		if (OrqolGate.isOriginRealms()) return true;
		return resources.getNamespaces().contains("originrealms")
			&& resources.getResource(Identifier.withDefaultNamespace(
				"textures/custom_ui/blight_titles/blighted_badlands_arena.png"))
				.filter(resource -> resource.sourcePackId().startsWith("server/")).isPresent();
	}

	public static void localize(Identifier file, NativeImage image, ResourceManager resources) {
		if (!file.getPath().startsWith("custom_ui/") || !file.getNamespace().equals("minecraft")) return;
		String key = file.toString();
		if (!LABELS.containsKey(key) || !isServerUi(resources) || !Lang.translationOn()) return;
		try {
			int w = image.getWidth(), h = image.getHeight();
			int[] pixels = image.getPixels();
			if (!render(key, w, h, pixels, font != null ? font : loadFont(resources))) return;
			for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) image.setPixel(x, y, pixels[y*w+x]);
		} catch (IOException | RuntimeException ignored) {
			// Custom font pack or unavailable base font. Do not interrupt a resource reload.
		}
	}

	static boolean render(String key, int w, int h, int[] pixels, Map<Integer,byte[]> glyphs) {
		var labels = LABELS.get(key);
		if (labels == null || w != labels.getFirst().width || h != labels.getFirst().height) return false;
		// An existing translation or a new server design always wins over a stale rectangle.
		CRC32 crc = new CRC32();
		for (int pixel : pixels) {
			int argb = pixel >>> 24 == 0 ? 0 : pixel;
			for (int shift = 24; shift >= 0; shift -= 8) crc.update(argb >>> shift);
		}
		if (crc.getValue() != labels.getFirst().crc) return false;
		for (Label l : labels) if (!l.text.codePoints().allMatch(glyphs::containsKey)) return false;
		// The two rows in each photo atlas are separate font cells laid out side by side.
		boolean quest = key.startsWith(QUEST_PATH);
		int cellHeight = PHOTO.contains(key) ? h / 2 : h;
		for (int row = 0; row < h; row += cellHeight) {
			if (!renderCell(labels, w, row, cellHeight, quest, pixels, glyphs)) return false;
		}
		return true;
	}

	private static boolean renderCell(List<Label> labels, int w, int row, int height, boolean quest,
			int[] pixels, Map<Integer,byte[]> glyphs) {
		int edge = -1;
		for (int p = row*w; p < (row+height)*w; p++) {
			if ((pixels[p] >>> 24) == 0) continue;
			if (quest && p >= w * (height / 2)) return false;
			edge = Math.max(edge, p % w);
		}
		if (edge < 0) return false;
		for (Label l : labels) if (l.y >= row && l.y < row+height) draw(l, w, edge, pixels, glyphs);
		// Keep the bitmap font advance even when the translated lines are shorter.
		for (int y = row; y < row+height; y++) if ((pixels[y*w+edge] >>> 24) != 0) return true;
		pixels[row*w+edge] = 0x01000000;
		return true;
	}

	private static void draw(Label label, int stride, int edge, int[] pixels, Map<Integer,byte[]> font) {
		int right = Math.min(label.x + label.w, edge + 1);
		int width = right - label.x;
		if (width < 1) return;
		for (int y = label.y; y < label.y + label.h; y++) {
			if (label.bg == 0) Arrays.fill(pixels, y * stride + label.x, y * stride + right, 0);
			else for (int i = y * stride + label.x; i < y * stride + right; i++)
				if (pixels[i] >>> 24 != 0) pixels[i] = label.bg;
		}
		if (label.text.isEmpty()) return; // English "to" at the end of a split prompt.
		int length = label.text.codePoints().map(cp -> font.get(cp).length / 2).sum();
		int size = Math.min(label.h, Math.min(24, width * 16 / length));
		if (size <= 0) return;
		int free = width - length * size / 16;
		int left = label.x + switch (label.align) {
			case "left" -> 0;
			case "right" -> free;
			default -> free / 2;
		};
		int top = label.y + (label.h - size) / 2;
		int offset = 0;
		for (int cp : label.text.codePoints().toArray()) {
			byte[] glyph = font.get(cp);
			int span = glyph.length / 2;
			int x0 = offset * size / 16, x1 = (offset + span) * size / 16;
			for (int y = 0; y < size; y++) for (int x = x0; x < x1; x++) {
				// A single nearest sample can erase entire strokes on a 10–14 px label.
				int ink = 0;
				for (int dy = 0; dy < 4; dy++) for (int dx = 0; dx < 4; dx++) {
					int sy = (8*y + 2*dy + 1) * 2 / size;
					int sx = (8*(x-x0) + 2*dx + 1) * span / (8*(x1-x0));
					if ((glyph[sy * (span/8) + sx/8] & (128 >> (sx%8))) != 0) ink++;
				}
				if (ink != 0) {
					int i = (top+y)*stride+left+x;
					if (label.bg == 0 || pixels[i] != 0) pixels[i] = tint(label.bg, label.fg, Math.min(16, ink*3/2));
				}
			}
			offset += span;
		}
	}

	private static int tint(int bg, int fg, int ink) {
		// All selected panels are translucent black. Preserve the panel under antialiased edges.
		int a = (bg >>> 24) * (16 - ink);
		int b = (fg >>> 24) * ink;
		if (a == 0) return (b / 16 << 24) | (fg & 0xffffff);
		int rgb = 0;
		for (int shift = 0; shift < 24; shift += 8)
			rgb |= (((fg >>> shift) & 255) * b / (a + b)) << shift;
		return ((a + b) / 16 << 24) | rgb;
	}
}

