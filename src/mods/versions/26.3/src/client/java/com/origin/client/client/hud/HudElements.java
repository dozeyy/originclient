package com.origin.client.client.hud;

import com.origin.client.client.OriginClientMod;
import com.origin.client.client.gui.OriginColorPicker;
import com.origin.client.client.gui.OriginUi;
import com.origin.client.client.mods.ClickStats;
import com.origin.client.client.mods.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.scores.Objective;

import java.util.ArrayList;
import java.util.List;

// Every movable HUD element: its owning mod, default placement, measured
// size, and renderer. One dispatcher draws them all; the HUD editor drags the
// same list. Settings are read LIVE from the Mods registry on every frame —
// flipping any option updates the element instantly, no restart.
//
// Sizing rule (Will): an element's measured box is always big enough for the
// element with EVERYTHING turned on, so the edit-screen outline never
// mismatches the content no matter which options are active.
public final class HudElements {
	public static final int TEXT = 0xFFE0E0E0;
	private static final int PANEL = 0x66101010;

	// Set by the HUD editor for its whole lifetime: elements that need worn
	// armor / an active potion to be visible draw sample content instead, and
	// measure/hit-testing see the same preview the render shows.
	public static volatile boolean editorPreview = false;

	// The mod menu sets this while open: the scoreboard sample sits at the right
	// edge and would stick out past the centered menu panel, so it's suppressed
	// there (the menu is in front of everything). The HUD editor leaves it false.
	public static volatile boolean suppressScoreboard = false;

	public interface Renderer {
		void render(GuiGraphicsExtractor g, Minecraft mc, int w, int h);
	}

	public record Element(String id, String modId, String label, HudPos defaults,
						  java.util.function.Function<Minecraft, int[]> measure, Renderer renderer) {
		public Element {
			measure = failSoft(id, measure);
		}

		public HudPos pos() {
			double[] d = null;
			try {
				d = ArmorSlotsHud.defaultSpot(id);   // pieces beside the hotbar make room for each other
			} catch (Throwable t) {
				// a malformed stored value must not take the HUD down: the usual spot, and the cause once in the log
				if (LOGGED_FAILURES.add(id + "/spot")) {
					com.origin.client.OriginClient.LOGGER.warn("Origin: HUD element '{}' can't make room beside the hotbar; it uses its usual spot", id, t);
				}
			}
			return HudPos.load(id, d != null ? new HudPos((int) d[0], d[1], d[2], d[3])
					: new HudPos(defaults.anchor, defaults.dx, defaults.dy, defaults.scale));
		}
	}

	// One element whose measure throws (a malformed stored value, a minimap, party or
	// cooldown list that breaks) must not take the HUD pass, the HUD editor or the Mod
	// Menu down with it: every caller goes through this wrapper, so the element measures
	// 0x0 (nothing drawn, nothing to place) until it recovers. Wrapped once per element at
	// construction, so the per-frame cost is one try block.
	private static java.util.function.Function<Minecraft, int[]> failSoft(String id, java.util.function.Function<Minecraft, int[]> measure) {
		return mc -> {
			try {
				return measure.apply(mc);
			} catch (Throwable t) {
				logOnce(id, "measure", t);
				return new int[]{0, 0};
			}
		};
	}

	// First failure per element and stage goes to the log; repeating it every frame would flood it.
	private static final java.util.Set<String> LOGGED_FAILURES = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

	private static void logOnce(String id, String stage, Throwable t) {
		if (LOGGED_FAILURES.add(id + "/" + stage)) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: HUD element '{}' failed to {}; it stays hidden while it fails", id, stage, t);
		}
	}

	public static final List<Element> ALL = new ArrayList<>();

	private static long fpsSampledAt = 0;
	private static int fpsSample = 0;

	// ---- shared option plumbing ----

	/** The mod's own Scale slider (1.0 when the mod has no such option). */
	private static float ms(String modId) {
		double s = Mods.num(modId, "scale");
		return (float) (s <= 0.05 ? 1.0 : s);
	}

	private static boolean chatOpen(Minecraft mc) {
		return mc.gui.screen() instanceof ChatScreen;
	}

	/** Standard text row backing, gated by the mod's Show Background toggle. Uses
	 *  the mod's OWN Background Color so the setting works identically on every HUD
	 *  (Will 2026-07-21 — this was a hardcoded PANEL, so fps/cps/server ignored it).
	 *  Every mod routed through here now carries a "bgColor" option (see Mods). */
	private static void bg(GuiGraphicsExtractor g, String modId, int w, int h) {
		if (Mods.bool(modId, "showBackground")) {
			OriginUi.panel(g, -3, -3, w + 6, h + 6, 5, OriginColorPicker.liveColor(modId, "bgColor"), 0);
		}
	}

	private static void bgColored(GuiGraphicsExtractor g, String modId, String colorKey, int w, int h) {
		bgColored(g, modId, colorKey, null, w, h);
	}

	/** `borderKey` null = no outline. Passing one makes the mod's Border Color
	 *  option real — Coordinates shipped that picker with nothing reading it. */
	private static void bgColored(GuiGraphicsExtractor g, String modId, String colorKey, String borderKey, int w, int h) {
		if (Mods.bool(modId, "showBackground")) {
			int border = borderKey == null ? 0 : OriginColorPicker.liveColor(modId, borderKey);
			OriginUi.panel(g, -3, -3, w + 6, h + 6, 5, OriginColorPicker.liveColor(modId, colorKey), border);
		}
	}

	// ---- current-content builders ----
	// measure() and render() both go through these, so the box (and the
	// edit-screen border) is always exactly the size of what's shown right now
	// and grows the instant an option adds content.

	private static String fpsText(Minecraft mc) {
		long now = System.currentTimeMillis();
		int opts = (Mods.bool("fps", "reverseOrder") ? 1 : 0) | (Mods.bool("fps", "showBrackets") ? 2 : 0)
				| (Mods.bool("fps", "showLows") ? 4 : 0) | (Mods.bool("fps", "showFrameTime") ? 8 : 0);
		boolean fresh = fpsText == null || opts != fpsTextOpts;
		fpsTextOpts = opts;
		if (now - fpsSampledAt > 250) {
			fpsSampledAt = now;
			fpsSample = mc.getFps();
			fresh = true;
		}
		if (fresh) {
			String txt = Mods.bool("fps", "reverseOrder") ? fpsSample + " FPS" : "FPS: " + fpsSample;
			if (Mods.bool("fps", "showLows")) {
				int low = FrameStats.onePercentLow();
				txt += Mods.bool("fps", "reverseOrder") ? " | " + (low > 0 ? low : "--") + " 1%" : " | 1%: " + (low > 0 ? low : "--");
			}
			if (Mods.bool("fps", "showFrameTime")) {
				txt += String.format(java.util.Locale.ROOT, " | %.1f ms", FrameStats.averageMs(250));
			}
			fpsText = Mods.bool("fps", "showBrackets") ? "[" + txt + "]" : txt;
		}
		return fpsText;
	}

	// Rebuilt with the sample (4x a second) or when an option flips, not every
	// frame: the 1% low sorts the frame ring.
	private static String fpsText;
	private static int fpsTextOpts = -1;

	private static final int GRAPH_H = 24, GRAPH_MIN_W = 90;
	/** The graph's top line: 30 FPS. Slower frames are clipped to it. */
	private static final float GRAPH_MAX_MS = 1000f / 30f;

	/**
	 * Frame-time graph under the FPS text: one bar per recent frame, newest on the
	 * right, height = frame time (top = 33 ms). Red = a spike, gold = a spike that
	 * a garbage-collection pause overlapped. A faint line marks 60 FPS (16.7 ms).
	 */
	private static void frameGraph(GuiGraphicsExtractor g, int x, int y, int w, int color) {
		int n = Math.min(w, FrameStats.count());
		int base = (color & 0x00FFFFFF) | 0x99000000;
		int y60 = y + GRAPH_H - Math.round(GRAPH_H * (16.7f / GRAPH_MAX_MS));
		g.fill(x, y60, x + w, y60 + 1, (color & 0x00FFFFFF) | 0x33000000);
		for (int i = 0; i < n; i++) {
			float ms = FrameStats.ms(i);
			int h = Math.max(1, Math.min(GRAPH_H, Math.round(GRAPH_H * ms / GRAPH_MAX_MS)));
			byte k = FrameStats.kind(i);
			int c = k == FrameStats.GC ? 0xFFE9C46A : k == FrameStats.SPIKE ? 0xFFD9675A : base;
			int bx = x + w - 1 - i;
			g.fill(bx, y + GRAPH_H - h, bx + 1, y + GRAPH_H, c);
		}
	}

	private static String cpsText() {
		String value = String.valueOf(ClickStats.leftCps());
		if (Mods.bool("cps", "rightClick")) {
			value += " | " + ClickStats.rightCps();
		}
		return !Mods.bool("cps", "showText") ? value
				: Mods.bool("cps", "reverseText") ? value + " CPS" : "CPS: " + value;
	}

	private static String serverText(Minecraft mc) {
		ServerData server = mc.getCurrentServer();
		if (server == null) {
			return "Singleplayer";
		}
		int players = mc.getConnection() != null ? mc.getConnection().getOnlinePlayers().size() : 0;
		return server.ip + " (" + players + ")";
	}

	private static List<String> coordsLines(Minecraft mc) {
		List<String> lines = new ArrayList<>();
		var pl = mc.player;
		if (pl == null) {
			return lines;
		}
		boolean dec = Mods.bool("coords", "decimal");
		String fx = dec ? String.format("%.1f", pl.getX()) : String.valueOf(pl.blockPosition().getX());
		String fy = dec ? String.format("%.1f", pl.getY()) : String.valueOf(pl.blockPosition().getY());
		String fz = dec ? String.format("%.1f", pl.getZ()) : String.valueOf(pl.blockPosition().getZ());
		boolean sx = Mods.bool("coords", "x"), sy = Mods.bool("coords", "y"), sz = Mods.bool("coords", "z");
		if (Mods.mode("coords", "listMode").equals("Horizontal")) {
			if (sx || sy || sz) {
				StringBuilder sb = new StringBuilder("XYZ:");
				if (sx) sb.append(' ').append(fx);
				if (sy) sb.append(sx ? " / " : " ").append(fy);
				if (sz) sb.append(sx || sy ? " / " : " ").append(fz);
				lines.add(sb.toString());
			}
		} else {
			if (sx) lines.add("X: " + fx);
			if (sy) lines.add("Y: " + fy);
			if (sz) lines.add("Z: " + fz);
		}
		if (Mods.bool("coords", "renderers")) {
			int c;
			try {
				// 26.2+ moved the rendered-section count to LevelExtractor (the call
				// vanilla's own F3 line makes, and the one Sodium answers for its graph).
				// LevelRenderer.visibleSections() is vanilla's own list, which Sodium
				// bypasses with its own section graph, so it read 0 or a stale number.
				c = mc.levelExtractor.countRenderedSections();
			} catch (Throwable t) {
				c = -1;
			}
			if (c >= 0) lines.add("C: " + c);
		}
		if (Mods.bool("coords", "direction")) {
			Direction d = pl.getDirection();
			lines.add(String.format("Facing: %s (%.0f°)",
					d.getName().substring(0, 1).toUpperCase() + d.getName().substring(1),
					net.minecraft.util.Mth.wrapDegrees(pl.getYRot())));
		}
		if (Mods.bool("coords", "biome") && mc.level != null) {
			lines.add("Biome: " + biomeName(mc.level.getBiome(BlockPos.containing(pl.position()))));
		}
		return lines;
	}

	// Biome display name: vanilla → Title Case ("Savanna Plateau" — first letter
	// of each word, Will 2026-07-21); modded → the designer's translated name if
	// they provide one, else the raw path — kept in the designer's own casing,
	// never force-cased. Vanilla has no biome lang keys, hence the manual casing.
	// Public: the Minimap's biome line uses this and biomeColor too.
	public static String biomeName(Holder<net.minecraft.world.level.biome.Biome> biome) {
		var key = biome.unwrapKey();
		if (key.isEmpty()) {
			return "Unknown";
		}
		var loc = key.get().identifier();   // 1.21.11: ResourceKey.location() -> identifier()
		String path = loc.getPath();
		if (loc.getNamespace().equals("minecraft")) {
			return titleCase(path.replace('_', ' '));
		}
		String tk = "biome." + loc.getNamespace() + "." + path;
		String disp = net.minecraft.network.chat.Component.translatable(tk).getString();
		return disp.equals(tk) ? path.replace('_', ' ') : disp;
	}

	private static String titleCase(String s) {
		StringBuilder sb = new StringBuilder(s.length());
		boolean cap = true;
		for (char c : s.toCharArray()) {
			if (c == ' ') {
				cap = true;
				sb.append(c);
			} else if (cap) {
				sb.append(Character.toUpperCase(c));
				cap = false;
			} else {
				sb.append(c);
			}
		}
		return sb.toString();
	}

	// Intuitive colour per biome family, keyword-matched on the id. Oceans scale
	// warm→cold (lighter→darker) and deepen for the deep_ variants.
	public static int biomeColor(Holder<net.minecraft.world.level.biome.Biome> biome) {
		var key = biome.unwrapKey();
		if (key.isEmpty()) {
			return TEXT;
		}
		String p = key.get().identifier().getPath().toLowerCase(java.util.Locale.ROOT);
		if (p.contains("warm_ocean")) return 0xFF4FB6FF;
		if (p.contains("lukewarm_ocean")) return p.contains("deep") ? 0xFF2A7FD6 : 0xFF3A97E6;
		if (p.contains("frozen_ocean")) return p.contains("deep") ? 0xFF7FB0DD : 0xFF9FCBF0;
		if (p.contains("cold_ocean")) return p.contains("deep") ? 0xFF163E86 : 0xFF1E56A8;
		if (p.contains("ocean")) return p.contains("deep") ? 0xFF15408F : 0xFF2166CC;
		if (p.contains("river")) return 0xFF3A97E6;
		if (p.contains("swamp") || p.contains("mangrove")) return 0xFF3A6B2A;
		if (p.contains("jungle")) return 0xFF2FA82F;
		if (p.contains("forest") || p.contains("taiga") || p.contains("grove") || p.contains("wooded")) return 0xFF3FA34D;
		if (p.contains("cherry")) return 0xFFFF9CC6;
		if (p.contains("savanna")) return 0xFFC7B24A;
		if (p.contains("plains") || p.contains("meadow") || p.contains("lush")) return 0xFF6FC24A;
		if (p.contains("beach")) return 0xFFEAD9A0;
		if (p.contains("desert")) return 0xFFE0C877;
		if (p.contains("badlands") || p.contains("mesa")) return 0xFFD1662B;
		if (p.contains("warped")) return 0xFF1FB6A6;
		if (p.contains("crimson") || p.contains("nether") || p.contains("basalt") || p.contains("soul")) return 0xFFC0392B;
		if (p.contains("frozen") || p.contains("snow") || p.contains("ice")) return 0xFFCFE6FF;
		if (p.contains("end") || p.contains("void")) return 0xFFCBB0FF;
		if (p.contains("mushroom")) return 0xFFC792E0;
		if (p.contains("dripstone")) return 0xFFB07A55;
		if (p.contains("deep_dark")) return 0xFF2A6E7A;
		if (p.contains("stony") || p.contains("windswept") || p.contains("hills") || p.contains("peaks")) return 0xFFB8B8B8;
		return TEXT;
	}

	/** Keystrokes vertical extent {top, bottom} of the currently-shown rows. */
	private static int[] ksBounds() {
		boolean mv = Mods.bool("keystrokes", "showMovement");
		boolean cl = Mods.bool("keystrokes", "showClicks");
		boolean sp = Mods.bool("keystrokes", "showSpace");
		int top = Integer.MAX_VALUE, bottom = 0;
		if (mv) {
			top = Math.min(top, 0);
			bottom = Math.max(bottom, 46);
		}
		if (cl) {
			top = Math.min(top, 48);
			bottom = Math.max(bottom, 62);
		}
		if (sp) {
			int t = (int) Math.max(1, Math.min(10, Mods.num("keystrokes", "spacebarThickness"))) + 4;
			top = Math.min(top, 64);
			bottom = Math.max(bottom, 64 + t);
		}
		if (top == Integer.MAX_VALUE) {
			top = 0;
			bottom = 10;
		}
		return new int[]{top, bottom};
	}

	// Reused every frame: the HUD asks for this list twice per frame (size, then
	// draw). Render thread only; each caller is done with it before the next call
	// refills it.
	private static final List<ItemStack> ARMOR_SCRATCH = new ArrayList<>(5);
	private static List<ItemStack> armorPreview;
	private static final net.minecraft.world.entity.EquipmentSlot[] ARMOR_SLOTS = {
			net.minecraft.world.entity.EquipmentSlot.FEET, net.minecraft.world.entity.EquipmentSlot.LEGS,
			net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.HEAD};

	private static List<ItemStack> armorItems(Minecraft mc) {
		List<ItemStack> items = ARMOR_SCRATCH;
		items.clear();
		if (mc.player != null) {
			// 1.21.11: armor moved from an Inventory list to EntityEquipment slots.
			for (var slot : ARMOR_SLOTS) {
				ItemStack s = mc.player.getItemBySlot(slot);
				if (!s.isEmpty()) {
					items.add(s);
				}
			}
			java.util.Collections.reverse(items); // helmet first
			if (!mc.player.getMainHandItem().isEmpty()) {
				items.add(mc.player.getMainHandItem());
			}
		}
		if (items.isEmpty() && editorPreview) {
			if (armorPreview == null) {
				armorPreview = List.of(com.origin.client.client.gui.ItemStacks.of(Items.DIAMOND_HELMET), com.origin.client.client.gui.ItemStacks.of(Items.DIAMOND_CHESTPLATE),
					com.origin.client.client.gui.ItemStacks.of(Items.DIAMOND_LEGGINGS), com.origin.client.client.gui.ItemStacks.of(Items.DIAMOND_BOOTS), com.origin.client.client.gui.ItemStacks.of(Items.DIAMOND_SWORD));
			}
			return armorPreview;
		}
		return items;
	}

	static {
		// ---- FPS ----
		add("fps", "fps", "FPS", HudPos.ofDefault("fps"), mc -> {
			float s = ms("fps");
			boolean graph = Mods.bool("fps", "showGraph");
			int tw = mc.font.width(fpsText(mc)) + 2;
			return new int[]{(int) ((graph ? Math.max(tw, GRAPH_MIN_W) : tw) * s), (int) ((graph ? 11 + 3 + GRAPH_H : 11) * s)};
		}, (g, mc, w, h) -> {
			float s = ms("fps");
			var p = g.pose();
			p.pushMatrix();
			p.scale(s, s);
			bg(g, "fps", (int) (w / s), (int) (h / s));
			int color = OriginColorPicker.liveColor("fps", "color");
			g.text(mc.font, fpsText(mc), 1, 1, color, Mods.bool("fps", "textShadow"));
			if (Mods.bool("fps", "showGraph")) {
				frameGraph(g, 1, 11 + 3, (int) (w / s) - 2, color);
			}
			p.popMatrix();
		});

		// ---- CPS ----
		add("cps", "cps", "CPS", HudPos.ofDefault("cps"), mc -> {
			float s = ms("cps");
			return new int[]{(int) ((mc.font.width(cpsText()) + 2) * s), (int) (11 * s)};
		}, (g, mc, w, h) -> {
			float s = ms("cps");
			var p = g.pose();
			p.pushMatrix();
			p.scale(s, s);
			bg(g, "cps", (int) (w / s), (int) (h / s));
			g.text(mc.font, cpsText(), 1, 1, OriginColorPicker.liveColor("cps", "color"), Mods.bool("cps", "textShadow"));
			p.popMatrix();
		});

		// ---- Coordinates ----
		add("coords", "coords", "Coords", HudPos.ofDefault("coords"), mc -> {
			float s = ms("coords");
			var lines = coordsLines(mc);
			int wMax = 1;
			for (String l : lines) {
				wMax = Math.max(wMax, mc.font.width(l));
			}
			int n = Math.max(1, lines.size());
			return new int[]{(int) ((wMax + 2) * s), (int) ((n * 10 + 2) * s)};
		}, (g, mc, w, h) -> {
			if (mc.player == null) {
				return;
			}
			if (chatOpen(mc) && !Mods.bool("coords", "showWhileTyping")) {
				return;
			}
			float s = ms("coords");
			var p = g.pose();
			p.pushMatrix();
			p.scale(s, s);
			bgColored(g, "coords", "bgColor", "borderColor", (int) (w / s), (int) (h / s));
			boolean shadow = Mods.bool("coords", "textShadow");
			var biomeH = mc.level != null ? mc.level.getBiome(BlockPos.containing(mc.player.position())) : null;
			int y = 1;
			for (String line : coordsLines(mc)) {
				int col = (biomeH != null && line.startsWith("Biome:")) ? biomeColor(biomeH) : TEXT;
				g.text(mc.font, line, 1, y, col, shadow);
				y += 10;
			}
			p.popMatrix();
		});

		// ---- Key Strokes ----
		add("keystrokes", "keystrokes", "Keystrokes", HudPos.ofDefault("keystrokes"), mc -> {
			float s = ks();
			int[] b = ksBounds();
			return new int[]{(int) (70 * s), (int) ((b[1] - b[0]) * s)};
		}, HudElements::renderKeystrokes);

		// ---- Potion Effects ----
		add("potionhud", "potionhud", "Potions", HudPos.ofDefault("potionhud"), mc -> {
			// width grows to the widest FULL name+time so nothing is ellipsised;
			// right-anchored, so it just extends further left to fit.
			var rows = potionRows(mc);
			int wMax = 60;
			for (PotionRow row : rows) {
				wMax = Math.max(wMax, 22 + rowTextWidth(mc, row));
			}
			return new int[]{wMax, Math.max(1, rows.size()) * 20};
		}, (g, mc, w, h) -> {
			if (mc.player == null) {
				return;
			}
			if (chatOpen(mc) && !Mods.bool("potionhud", "showWhileTyping")) {
				return;
			}
			var rows = potionRows(mc);
			if (rows.isEmpty()) {
				return; // nothing active in-game: no box, no background at all
			}
			// background hugs the actual rows — one effect gets a one-row
			// backing, more effects grow it; never a big empty gray area
			if (Mods.bool("potionhud", "showBackground")) {
				int wAct = 0;
				for (PotionRow row : rows) {
					wAct = Math.max(wAct, 22 + rowTextWidth(mc, row));
				}
				OriginUi.panel(g, -3, -3, wAct + 6, rows.size() * 20 + 4, 5,
						OriginColorPicker.liveColor("potionhud", "bgColor"), 0);
			}
			int y = 0;
			for (PotionRow row : rows) {
				drawEffectRow(g, mc, y, row.effect, row.duration, row.infinite, row);
				y += 20;
			}
		});

		// ---- Armor Status ----
		add("armorhud", "armorhud", "Armor", HudPos.ofDefault("armorhud"), mc -> {
			if (ArmorSlotsHud.on()) {
				return new int[]{0, 0};   // the other look is in use (next piece)
			}
			var items = armorItems(mc);
			int n = Math.max(1, items.size());
			boolean vertical = Mods.mode("armorhud", "listMode").equals("Vertical");
			boolean dur = !Mods.mode("armorhud", "durabilityPos").equals("Hidden");
			// Vertical with the numbers Below: each row is the item plus its number (27 px, so a
			// number never sits on the next piece) in a column as wide as a centred number
			if (vertical && Mods.mode("armorhud", "durabilityPos").equals("Below")) {
				return new int[]{24, n * 27};
			}
			return vertical ? new int[]{19 + (dur ? 34 : 0), n * 19} : new int[]{n * 19, 17 + (dur ? 10 : 0)};
		}, HudElements::renderArmor);
		// Armor Status -> Hotbar Slots: the same mod's other look, with its own saved spot
		add(ArmorSlotsHud.ID, "armorhud", "Armor", HudPos.ofDefault("armorslots"),
				ArmorSlotsHud::size, ArmorSlotsHud::render);

		// ---- Server Address ----
		add("serveraddress", "serveraddress", "Server IP", HudPos.ofDefault("serveraddress"), mc -> {
			float s = ms("serveraddress");
			int iconW = Mods.bool("serveraddress", "serverIcon") ? 15 : 0;
			return new int[]{(int) ((iconW + mc.font.width(serverText(mc)) + 2) * s), (int) (13 * s)};
		}, (g, mc, w, h) -> {
			float s = ms("serveraddress");
			var p = g.pose();
			p.pushMatrix();
			p.scale(s, s);
			bg(g, "serveraddress", (int) (w / s), (int) (h / s));
			boolean shadow = Mods.bool("serveraddress", "textShadow");
			int color = OriginColorPicker.liveColor("serveraddress", "color");
			int x = 0;
			if (Mods.bool("serveraddress", "serverIcon")) {
				OriginUi.icon(g, "serveraddress", 0, 0, 12, color);
				x = 15;
			}
			g.text(mc.font, serverText(mc), x, 2, color, shadow);
			p.popMatrix();
		});

		// ---- Sprint/Sneak state ----
		add("sprintstate", "togglesprint", "Sprint state", HudPos.ofDefault("sprintstate"), mc -> text("Sprint (Toggled)"),
				(g, mc, w, h) -> {
					// not while typing: the chat input bar covers this bottom-left line
					if (!Mods.bool("togglesprint", "hud") || chatOpen(mc)) {
						return;
					}
					var f = OriginClientMod.FEATURES;
					String s = f.sprintToggledOn ? "Sprint (Toggled)" : f.sneakToggledOn ? "Sneak (Toggled)" : null;
					if (s == null && editorPreview) {
						s = "Sprint (Toggled)";
					}
					if (s != null) {
						g.text(mc.font, s, 0, 0, TEXT);
					}
				});

		// ---- Scoreboard (movable + editable) ----
		// A real draggable element: default at the right edge, centred (id "scoreboard",
		// HudPos loaded by scoreboardPos()). In the editor it shows the sample; in-game
		// it draws nothing here (the vanilla sidebar draws, repositioned by the mixin).
		add("scoreboard", "scoreboard", "Scoreboard", HudPos.ofDefault("scoreboard"),
				mc -> scoreboardSize(),
				(g, mc, w, h) -> {
					if (editorPreview && !suppressScoreboard) {
						drawEditorScoreboard(g);
					}
				});

		// ---- Locator Bar (Separate/movable mode) ----
		// The draggable placement element for the separate locator bar. In normal
		// gameplay the bar itself is drawn by WaypointHud.renderBars from the vanilla
		// hotbar layer (same batch context as the XP bar — required so the gems land
		// on top of the sprite); this element only draws the PREVIEW in the HUD
		// editor / mod menu, and provides the drag target. Measuring 0×0 while off
		// keeps it out of the editor until separate mode is enabled.
		add("locatorbar", "waypoints", "Locator Bar", HudPos.ofDefault("locatorbar"),
				mc -> locatorBarActive() ? new int[]{182, 5} : new int[]{0, 0},
				(g, mc, w, h) -> {
					if (locatorBarActive() && (editorPreview || mc.gui.screen() instanceof HudEditorScreen)) {
						com.origin.client.client.waypoints.WaypointHud.drawBar(g, mc, 0, 0, w, true);
					}
				});

		// ---- Lunar-parity readouts (Clock, Ping, Direction HUD, ...) ----
		Readouts.register();
	}

	private static boolean locatorBarActive() {
		return Mods.bool("waypoints", "locatorBar") && Mods.bool("waypoints", "separateBar");
	}

	// ---- Lunar parity, batch 2 (2026-10-11): Boss Bar, Titles, Cooldowns ----
	// A second static block, after the first, so ALL already holds the original
	// elements. Boss Bar and Titles follow the Scoreboard split: the element is the
	// drag target + editor sample, and their mixins draw the real thing from
	// vanilla's own layer at this element's position. Cooldowns is a plain element.
	static {
		add("bossbar", "bossbar", "Boss Bar", BossBarHud.defaultPos(),
				mc -> BossBarHud.size(),
				(g, mc, w, h) -> {
					if (editorPreview) {
						BossBarHud.renderSample(g);
					}
				});
		add("titles", "titles", "Titles", TitlesHud.defaultPos(),
				mc -> TitlesHud.editorSize(),
				(g, mc, w, h) -> {
					if (editorPreview && Mods.bool("titles", "showInHudEditor")) {
						TitlesHud.renderSample(g);
					}
				});
		add("cooldowns", "cooldowns", "Cooldowns", HudPos.ofDefault("cooldowns"),
				CooldownsHud::size, CooldownsHud::render);
	}

	// ---- Lunar parity, batch 4a (2026-10-11): Minimap ----
	// Its own static block so it merges cleanly; the map, its terrain scan and its
	// full-screen view live in the minimap package.
	static {
		add("minimap", "minimap", "Minimap", com.origin.client.client.minimap.MinimapHud.defaultPos(),
				com.origin.client.client.minimap.MinimapHud::size, com.origin.client.client.minimap.MinimapHud::render);
	}

	// ---- Lunar parity: Hypixel Bed Wars (2026-10-11) ----
	// Its own static block so it merges cleanly: Resource Counter + Teammates.
	static {
		BedwarsHud.register();
	}

	// ---- Origin originals: Portal Calculator (2026-10-12) ----
	static {
		PortalCalcHud.register();
	}

	// ---- Origin originals: Friends & Party (2026-10-12) ----
	// The Party HUD (docs/SOCIAL.md C): name, health, distance, direction per
	// member in a LAN world, names + online status elsewhere. Left edge under
	// the top-left stack (HudLayout); shown in the editor only while you're in a party.
	static {
		add("party", com.origin.client.client.social.Social.MOD, "Party", HudPos.ofDefault("party"),
				com.origin.client.client.social.PartyWorld::hudSize, com.origin.client.client.social.PartyWorld::hudRender);
	}

	// Package-private so Readouts (the Lunar-parity readouts) registers into the same list.
	static void add(String id, String modId, String label, HudPos def,
							java.util.function.Function<Minecraft, int[]> measure, Renderer r) {
		ALL.add(new Element(id, modId, label, def, measure, r));
	}

	private static int[] text(String sample) {
		return new int[]{Minecraft.getInstance().font.width(sample), 10};
	}

	private static String trim(Minecraft mc, String s, int px) {
		return mc.font.width(s) <= px ? s : mc.font.plainSubstrByWidth(s, px - 6) + "…";
	}

	// ---- potions ----

	private record PotionRow(Holder<MobEffect> effect, int duration, boolean infinite, int amplifier) {
		PotionRow(Holder<MobEffect> effect, int duration, boolean infinite) {   // editor preview rows: level I
			this(effect, duration, infinite, 0);
		}
	}

	/** A row's text exactly as drawEffectRow draws it: {name, time}, name null when only
	 *  the time shows (Minimal, or Effect Name off). The ONE source for both the drawing
	 *  and the background width, so the box always matches the text (Uppercase used to
	 *  run past it, Minimal left an empty box). */
	private static String[] rowText(PotionRow row) {
		int secs = row.duration / 20;
		String time = row.infinite ? "∞"
				: Mods.bool("potionhud", "formattedDurations")
				? secs / 60 + ":" + Readouts.pad2(secs % 60)
				: secs + "s";
		if (!Mods.bool("potionhud", "effectName") || Mods.bool("potionhud", "minimal")) {
			return new String[]{null, time};
		}
		String name = row.effect.value().getDisplayName().getString();
		// the level like vanilla's inventory: amplifier 0 = no suffix, 1 = "II" ... 9 = "X"
		if (row.amplifier >= 1 && row.amplifier <= 9) {
			name += " " + net.minecraft.network.chat.Component.translatable("enchantment.level." + (row.amplifier + 1)).getString();
		}
		if (Mods.bool("potionhud", "uppercase")) {
			name = name.toUpperCase(java.util.Locale.ROOT);
		}
		return new String[]{name, time};
	}

	private static int rowTextWidth(Minecraft mc, PotionRow row) {
		String[] t = rowText(row);
		return t[0] == null ? mc.font.width(t[1]) : mc.font.width(t[0] + " " + t[1]);
	}

	private static List<PotionRow> potionRows(Minecraft mc) {
		List<PotionRow> rows = new ArrayList<>();
		if (mc.player != null) {
			boolean excludePerm = Mods.bool("potionhud", "excludePermanent");
			for (MobEffectInstance e : mc.player.getActiveEffects()) {
				// beacon and conduit buffs are ambient: a short duration refreshed for as long as
				// you stay in range, never infinite, so they need their own check (the tip's own example)
				if (excludePerm && (e.isInfiniteDuration() || e.isAmbient())) {
					continue;
				}
				rows.add(new PotionRow(e.getEffect(), e.getDuration(), e.isInfiniteDuration(), e.getAmplifier()));
			}
		}
		if (rows.isEmpty() && editorPreview) {
			rows.add(new PotionRow(MobEffects.SPEED, 83 * 20, false));
			rows.add(new PotionRow(MobEffects.STRENGTH, 45 * 20, false));
		}
		return rows;
	}

	private static void drawEffectRow(GuiGraphicsExtractor g, Minecraft mc, int y, Holder<MobEffect> effect, int duration, boolean infinite, PotionRow row) {
		int secs = duration / 20;
		// Blink: within the threshold, the row pulses like vanilla's expiring icons
		if (!infinite && Mods.bool("potionhud", "blink")
				&& secs < Mods.num("potionhud", "blinkDuration")
				&& (System.currentTimeMillis() / 400) % 2 == 0) {
			return;
		}
		try {
			// 1.21.11: effect icons come from Gui.getMobEffectSprite (an Identifier,
			// not an atlas sprite) and blitSprite takes the RenderPipeline. Already
			// fail-soft (the catch below falls back to a flat color swatch).
			var sprite = mc.gui.hud.getMobEffectSprite(effect);
			g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, 0, y, 18, 18);
		} catch (Throwable t) {
			g.fill(2, y + 4, 12, y + 14, 0xFF000000 | effect.value().getColor());
		}
		boolean shadow = Mods.bool("potionhud", "textShadow");
		String[] text = rowText(row);   // the same text rowTextWidth measures
		boolean showName = text[0] != null;
		String name = text[0];
		String time = text[1];
		int nameColor = Mods.bool("potionhud", "colorByEffect")
				? 0xFF000000 | effect.value().getColor()
				: OriginColorPicker.liveColor("potionhud", "textColor");
		int timeColor = OriginColorPicker.liveColor("potionhud", "durationColor");
		int x = 22;
		if (!showName) {
			g.text(mc.font, time, x, y + 5, timeColor, shadow);
			return;
		}
		String nm = name;   // full name, never trimmed (the box grows to fit)
		if (Mods.bool("potionhud", "reversedText")) {
			g.text(mc.font, time, x, y + 5, timeColor, shadow);
			g.text(mc.font, nm, x + mc.font.width(time + " "), y + 5, nameColor, shadow);
		} else {
			g.text(mc.font, nm, x, y + 5, nameColor, shadow);
			g.text(mc.font, time, x + mc.font.width(nm + " "), y + 5, timeColor, shadow);
		}
	}

	// ---- armor ----

	private static void renderArmor(GuiGraphicsExtractor g, Minecraft mc, int w, int h) {
		if (mc.player == null || ArmorSlotsHud.on()) {
			return;
		}
		List<ItemStack> items = armorItems(mc);
		if (items.isEmpty()) {
			return; // no armor / no held item in-game: draw nothing at all
		}
		boolean vertical = Mods.mode("armorhud", "listMode").equals("Vertical");
		String durPos = Mods.mode("armorhud", "durabilityPos");
		boolean shadow = Mods.bool("armorhud", "textShadow");
		int textColor = OriginColorPicker.liveColor("armorhud", "textColor");
		if (Mods.bool("armorhud", "showBackground")) {
			// background hugs however many pieces are actually worn, growing
			// piece by piece — never the full-loadout gray slab
			boolean dur = !durPos.equals("Hidden");
			int wAct = vertical ? (durPos.equals("Below") ? 24 : 19 + (dur ? 34 : 0)) : items.size() * 19;   // = the measured box
			int hAct = vertical ? items.size() * (durPos.equals("Below") ? 27 : 19) : 17 + (dur ? 10 : 0);
			OriginUi.panel(g, -3, -3, wAct + 6, hAct + 6, 5, OriginColorPicker.liveColor("armorhud", "bgColor"), 0);
		}

		// Durability "Left" (vertical list): the numbers take the box's left 34 px and the
		// items sit to their right, so nothing draws left of the element (it used to run
		// off-screen at the default bottom-left spot).
		// Durability "Below" (vertical list): items sit 4 px in, so a number centred under one
		// (up to 4 digits / "100%") stays inside the 24 px column.
		int x = vertical && durPos.equals("Left") ? 34 : vertical && durPos.equals("Below") ? 4 : 0, y = 0;
		for (ItemStack stack : items) {
			g.item(stack, x, y);
			if (Mods.bool("armorhud", "itemCount")) {
				g.itemDecorations(mc.font, stack, x, y);
			}
			if (!durPos.equals("Hidden") && stack.isDamageableItem()) {
				int remaining = stack.getMaxDamage() - stack.getDamageValue();
				String txt = Mods.mode("armorhud", "damageDisplay").equals("Percent")
						? (int) Math.round(remaining * 100.0 / stack.getMaxDamage()) + "%"
						: String.valueOf(remaining);
				// Left/Right placements only make sense stacked vertically; in
				// the horizontal row they'd overflow the box, so fall to Below.
				String pos2 = vertical ? durPos : "Below";
				int tx = switch (pos2) {
					case "Left" -> x - mc.font.width(txt) - 2;
					case "Below" -> x + (16 - mc.font.width(txt)) / 2;
					default -> x + 19; // Right
				};
				int ty = pos2.equals("Below") ? y + 17 : y + 5;
				// Damage Color: below the threshold (Percent <25% remaining, or
					// Value <50 durability left) the durability text switches colour.
					boolean armorLow = Mods.mode("armorhud", "damageThreshold").equals("Value")
							? remaining <= 50 : remaining * 100.0 / stack.getMaxDamage() <= 25.0;
					g.text(mc.font, txt, tx, ty,
							armorLow ? OriginColorPicker.liveColor("armorhud", "damageColor") : textColor, shadow);
			}
			if (vertical) {
				y += durPos.equals("Below") ? 27 : 19;
			} else {
				x += 19;
			}
		}
	}

	// ---- keystrokes ----

	/** Combined size factor: the mod's Scale slider x its Box Size slider. */
	private static float ks() {
		double s = Mods.num("keystrokes", "scale");
		double b = Mods.num("keystrokes", "boxSize");
		return (float) ((s <= 0.05 ? 1 : s) * (b <= 0.05 ? 1 : b));
	}

	private static void renderKeystrokes(GuiGraphicsExtractor g, Minecraft mc, int w, int h) {
		float s = ks();
		var p = g.pose();
		p.pushMatrix();
		p.scale(s, s);
		p.translate(0f, (float) -ksBounds()[0]); // hug the topmost shown row
		var o = mc.options;
		boolean movement = Mods.bool("keystrokes", "showMovement");
		boolean arrows = Mods.bool("keystrokes", "arrows");
		if (movement) {
			key(g, mc, 24, 0, 22, 22, arrows ? "↑" : "W", o.keyUp.isDown());
			key(g, mc, 0, 24, 22, 22, arrows ? "←" : "A", o.keyLeft.isDown());
			key(g, mc, 24, 24, 22, 22, arrows ? "↓" : "S", o.keyDown.isDown());
			key(g, mc, 48, 24, 22, 22, arrows ? "→" : "D", o.keyRight.isDown());
		}
		if (Mods.bool("keystrokes", "showClicks")) {
			key(g, mc, 0, 48, 34, 14, "LMB", ClickStats.leftDown());
			key(g, mc, 36, 48, 34, 14, "RMB", ClickStats.rightDown());
		}
		if (Mods.bool("keystrokes", "showSpace")) {
			int thick = (int) Math.max(1, Math.min(10, Mods.num("keystrokes", "spacebarThickness"))) + 4;
			key(g, mc, 0, 64, 70, thick, "", o.keyJump.isDown());
		}
		p.popMatrix();
	}

	private static void key(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int w, int h, String label, boolean down) {
		// Key Fade Delay drives the press/release fade between the two color sets
		double fade = Math.max(50, Mods.num("keystrokes", "keyFadeDelay"));
		float k = OriginUi.anim("ks:" + label + x, down, fade);
		int bgUp = OriginColorPicker.liveColor("keystrokes", "bgColor");
		int bgDown = OriginColorPicker.liveColor("keystrokes", "bgColorPressed");
		int fill = com.origin.client.client.theme.OriginTheme.lerpColor(bgUp, bgDown, k);
		g.fill(x, y, x + w, y + h, fill);
		if (Mods.bool("keystrokes", "border")) {
			int t = (int) Math.max(0, Math.min(4, Math.round(Mods.num("keystrokes", "borderThickness"))));   // 0 = no border
			int bc = OriginColorPicker.liveColor("keystrokes", "borderColor");
			// top/bottom span full width; left/right fill only the gap between them
			// so corner pixels are never drawn twice (which made corners darker
			// than the straight edges at higher opacity).
			g.fill(x, y, x + w, y + t, bc);
			g.fill(x, y + h - t, x + w, y + h, bc);
			g.fill(x, y + t, x + t, y + h - t, bc);
			g.fill(x + w - t, y + t, x + w, y + h - t, bc);
		}
		if (!label.isEmpty()) {
			int up = OriginColorPicker.liveColor("keystrokes", "color");
			int dn = OriginColorPicker.liveColor("keystrokes", "textColorPressed");
			int tc = com.origin.client.client.theme.OriginTheme.lerpColor(up, dn, k);
			int tw = mc.font.width(label);
			g.text(mc.font, label, x + (w - tw) / 2, y + (h - 8) / 2, tc, Mods.bool("keystrokes", "textShadow"));
		}
	}

	/** Per-module rounded backing at the element's own opacity (0 = none). */
	// Toast slots taken right now, from this version's toast manager (ToastBand reads it).
	private static int toastSlots(Minecraft mc) {
		try {
			return ToastBand.slots(mc.gui.toastManager());
		} catch (Throwable t) {
			return 0;
		}
	}

	public static void drawBacking(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, int w, int h, double bg) {
		if (bg <= 0.01 || w <= 0 || h <= 0) {   // 0x0 = a hidden piece: no backing either
			return;
		}
		int a = (int) (bg * 255);
		OriginUi.panel(g, x - 4, y - 4, w + 8, h + 8, 6, (a << 24) | 0x0E0E0E, 0);
	}

	/** Draws just the Potion element over an open inventory/container screen
	 *  (the normal HUD pass is skipped while a screen is open, so "Show In
	 *  Inventory" needs its own draw). */
	public static void renderInInventory(GuiGraphicsExtractor g) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || !Mods.on("potionhud")) {
			return;
		}
		for (Element e : ALL) {
			if (!e.modId().equals("potionhud")) {
				continue;
			}
			HudPos pos = e.pos();
			int[] size = e.measure().apply(mc);
			double w = size[0] * pos.scale, h = size[1] * pos.scale;
			double x = pos.x(g.guiWidth(), w), y = pos.y(g.guiHeight(), h);
			y = ToastBand.below(x, y, w, g.guiWidth(), toastSlots(mc));   // the same spot as renderAll, or it draws twice
			var p = g.pose();
			p.pushMatrix();
			p.translate((float) x, (float) y);
			p.scale((float) pos.scale, (float) pos.scale);
			try {
				e.renderer().render(g, mc, size[0], size[1]);
			} catch (Throwable ignored) {
			}
			p.popMatrix();
		}
	}

	// The Scoreboard is a real draggable HUD element ("scoreboard" in ALL). With the mod
	// on, Origin draws the server's sidebar itself: GuiScoreboardMixin hands over the
	// Objective and cancels vanilla's draw, so Hide Numbers, Text Shadow, Border (+
	// Thickness), Header Color and Background Color apply to the REAL board, laid out
	// exactly like the editor sample (they used to change only the sample). The board's
	// own measured size is the element's size, so the editor box, the scale pivot and the
	// board agree -- the old pivot used the sample's size and wide boards (Hypixel's)
	// landed off-screen. Any failure falls back to vanilla's sidebar.
	private static final Component SB_TITLE = Component.literal("Origin Network");
	private static final String[][] SB_ROWS = {
			{"Rank: ", "VIP"}, {"Coins: ", "1,234"}, {"Wins: ", "42"},
			{"Map: ", "Skylands"}, {"Players: ", "12/16"}};
	private static final Component[] SB_NAMES = new Component[SB_ROWS.length];
	private static final Component[] SB_SCORES = new Component[SB_ROWS.length];
	static {
		for (int i = 0; i < SB_ROWS.length; i++) {
			SB_NAMES[i] = Component.literal(SB_ROWS[i][0]);
			SB_SCORES[i] = Component.literal(SB_ROWS[i][1]);
		}
	}

	// The last real board GuiScoreboardMixin saw (render thread only).
	private static Component boardTitle;
	private static Component[] boardNames = new Component[0];
	private static Component[] boardScores = new Component[0];
	private static long boardSeenAt;

	/** A server board was on screen within the last half second. */
	private static boolean boardShown() {
		return boardTitle != null && System.currentTimeMillis() - boardSeenAt < 500;
	}

	public static int[] sampleScoreboardSize() {
		return boardSize(SB_TITLE, SB_NAMES, SB_SCORES);
	}

	/** The scoreboard element's size: the real board while one is shown, else the sample. */
	public static int[] scoreboardSize() {
		return boardShown() ? boardSize(boardTitle, boardNames, boardScores) : sampleScoreboardSize();
	}

	/** The scoreboard element's placement — shared by the editor element AND the
	 *  mixin that draws the real sidebar. Default: right edge (inset 3), centred. */
	public static HudPos scoreboardPos() {
		return HudPos.load("scoreboard", HudPos.ofDefault("scoreboard"));
	}

	/** GuiScoreboardMixin, in place of vanilla's sidebar (mod on, not hidden). Draws the
	 *  board at the element's HudPos + scale, the same transform renderAll uses.
	 *  false = Origin couldn't, vanilla's sidebar draws instead. */
	public static boolean drawRealScoreboard(GuiGraphicsExtractor g, Objective objective) {
		try {
			collectBoard(objective);
			Minecraft mc = Minecraft.getInstance();
			if (mc.gui.screen() instanceof HudEditorScreen) {
				return true;   // the HUD editor draws it as the draggable element
			}
			HudPos p = scoreboardPos();
			int[] sz = boardSize(boardTitle, boardNames, boardScores);
			double w = sz[0] * p.scale, h = sz[1] * p.scale;
			double x = p.x(g.guiWidth(), w), y = p.y(g.guiHeight(), h);
			var pose = g.pose();
			pose.pushMatrix();
			try {
				pose.translate((float) x, (float) y);
				pose.scale((float) p.scale, (float) p.scale);
				drawBoard(g, boardTitle, boardNames, boardScores, 0xFFFFFFFF, 0xFFFFFFFF);
			} finally {
				pose.popMatrix();
			}
			return true;
		} catch (Throwable t) {
			boardTitle = null;
			return false;
		}
	}

	// 1.20.3+: vanilla's rows -- entries not hidden, highest score first then name
	// (case-insensitive), top 15; numbers in the objective's own format (blank on
	// servers that hide them), names with their team prefix/suffix.
	private static void collectBoard(Objective objective) {
		var scoreboard = objective.getScoreboard();
		var format = objective.numberFormatOrDefault(net.minecraft.network.chat.numbers.StyledFormat.SIDEBAR_DEFAULT);
		List<net.minecraft.world.scores.PlayerScoreEntry> list = new ArrayList<>();
		for (net.minecraft.world.scores.PlayerScoreEntry e : scoreboard.listPlayerScores(objective)) {
			if (!e.isHidden()) {
				list.add(e);
			}
		}
		list.sort(java.util.Comparator.comparingInt(net.minecraft.world.scores.PlayerScoreEntry::value).reversed()
				.thenComparing(net.minecraft.world.scores.PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER));
		int n = Math.min(15, list.size());
		Component[] names = new Component[n];
		Component[] scores = new Component[n];
		for (int i = 0; i < n; i++) {
			net.minecraft.world.scores.PlayerScoreEntry e = list.get(i);
			names[i] = net.minecraft.world.scores.PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(e.owner()), e.ownerName());
			scores[i] = e.formatValue(format);
		}
		boardTitle = objective.getDisplayName();
		boardNames = names;
		boardScores = scores;
		boardSeenAt = System.currentTimeMillis();
	}

	/** {w, h} of a board: title line + one line per row, numbers right-aligned. */
	private static int[] boardSize(Component title, Component[] names, Component[] scores) {
		var font = Minecraft.getInstance().font;
		boolean hideNums = Mods.bool("scoreboard", "hideNumbers");
		int w = font.width(title);
		for (int i = 0; i < names.length; i++) {
			int nw = hideNums ? 0 : font.width(scores[i]);
			w = Math.max(w, font.width(names[i]) + (nw > 0 ? nw + 10 : 0));
		}
		int lineH = font.lineHeight + 1;
		return new int[]{w + 6, (names.length + 1) * lineH + 3};
	}

	// The HUD editor's element: the real board while a server shows one, else the sample.
	// Drawn at LOCAL (0,0) — the caller has already translated and scaled.
	private static void drawEditorScoreboard(GuiGraphicsExtractor g) {
		if (Mods.bool("scoreboard", "hideScoreboard")) {
			return;
		}
		if (boardShown()) {
			drawBoard(g, boardTitle, boardNames, boardScores, 0xFFFFFFFF, 0xFFFFFFFF);
		} else {
			drawBoard(g, SB_TITLE, SB_NAMES, SB_SCORES, TEXT, 0xFFE05555);
		}
	}

	// One layout for the sample and the real board, at LOCAL (0,0). Text colours are the
	// fallbacks: a server's own coloured title / team names / number format win over them.
	private static void drawBoard(GuiGraphicsExtractor g, Component title, Component[] names, Component[] scores,
			int nameColor, int scoreColor) {
		var font = Minecraft.getInstance().font;
		boolean hideNums = Mods.bool("scoreboard", "hideNumbers");
		boolean shadow = Mods.bool("scoreboard", "textShadow");
		int headerColor = OriginColorPicker.liveColor("scoreboard", "headerColor");
		int bg = OriginColorPicker.liveColor("scoreboard", "bgColor");
		int[] sz = boardSize(title, names, scores);
		int boxW = sz[0], contentH = sz[1];
		int lineH = font.lineHeight + 1;
		OriginUi.panel(g, 0, 0, boxW, contentH, 0, bg, 0);
		if (Mods.bool("scoreboard", "border")) {
			int bt = (int) Math.max(0, Math.min(4, Math.round(Mods.num("scoreboard", "borderThickness"))));   // 0 = no border
			if (bt > 0) {
				int bc = OriginColorPicker.liveColor("scoreboard", "borderColor");
				g.fill(0, 0, boxW, bt, bc);
				g.fill(0, contentH - bt, boxW, contentH, bc);
				g.fill(0, 0, bt, contentH, bc);
				g.fill(boxW - bt, 0, boxW, contentH, bc);
			}
		}
		int ty = 2;
		g.text(font, title, (boxW - font.width(title)) / 2, ty, headerColor, shadow);
		ty += lineH + 1;
		for (int i = 0; i < names.length; i++) {
			g.text(font, names[i], 3, ty, nameColor, shadow);
			if (!hideNums) {
				g.text(font, scores[i], boxW - 3 - font.width(scores[i]), ty, scoreColor, shadow);
			}
			ty += lineH;
		}
	}

	/** Origin HUD passes drawn so far (render thread only). The in-world smoke step
	 *  (OriginDevWorld.inWorldTick) waits for it to climb: proof the HUD really drew in a world. */
	public static long passes;

	/** True while the F3 debug screen is up (26.x: the debug-entries overlay, as FpsCoachTips
	 *  reads it; single always-on lines don't count). A read that fails counts as closed. */
	private static boolean debugScreenOpen(Minecraft mc) {
		try {
			return mc.debugEntries.isOverlayVisible();
		} catch (Throwable t) {
			return false;
		}
	}

	/** Main in-game dispatcher: draws every enabled element at its anchored,
	 *  scaled position. Skipped entirely while the HUD editor is open (the
	 *  editor draws its own draggable versions). */
	public static void renderAll(GuiGraphicsExtractor g) {
		Minecraft mc = Minecraft.getInstance();
		if (FrameWatch.idle()) {
			return;   // window minimised: skip Origin's HUD, nobody can see it
		}
		// F3 is open: its text sits where the HUD's default spots are, so the anchored
		// elements step aside. The world-projected overlays after the loop (waypoint labels,
		// party pings) still draw: walking to a waypoint with F3 open is when you want both (MAP-1).
		boolean debugOpen = debugScreenOpen(mc);
		if (mc.player == null || mc.gui.hud.isHidden() || mc.gui.screen() instanceof HudEditorScreen) {
			return;
		}
		passes++;
		int sw = g.guiWidth(), sh = g.guiHeight();
		for (Element e : ALL) {
			if (debugOpen || !Mods.on(e.modId())) {
				continue;
			}
			HudPos pos = e.pos();
			int[] size = e.measure().apply(mc);
			double w = size[0] * pos.scale, h = size[1] * pos.scale;
			double x = pos.x(sw, w), y = pos.y(sh, h);
			if (e.id().equals("potionhud")) {
				y = ToastBand.below(x, y, w, sw, toastSlots(mc));   // step below any toasts showing (JG-9)
			}
			drawBacking(g, (int) x, (int) y, (int) w, (int) h, pos.bg);
			var p = g.pose();
			p.pushMatrix();
			p.translate((float) x, (float) y);
			p.scale((float) pos.scale, (float) pos.scale);
			try {
				if (e.id().equals(ArmorSlotsHud.ID)) {
					ArmorSlotsHud.drawnAt(x, y, pos.scale, size[1]);
				}
				e.renderer().render(g, mc, size[0], size[1]);
			} catch (Throwable t) {
				// One bad element must never take the HUD down.
				logOnce(e.id(), "draw", t);
			}
			p.popMatrix();
		}
		// Team View markers (Lunar parity): screen-projected like the waypoint
		// overlay below; 1.21.1 drew them from HudRenderCallback (see ServerMods).
		try {
			com.origin.client.client.mods.TeamView.render(g);
		} catch (Throwable t) {
			// fail-soft
		}
		// Party markers + pings (Friends & Party): the same screen-projected overlay.
		try {
			com.origin.client.client.social.PartyWorld.renderMarkers(g);
		} catch (Throwable t) {
			// never takes the HUD down
		}
		// Waypoint icon/name/distance overlay — screen-projected so it's always
		// visible (through blocks) and untouched by world lighting/shaders.
		try {
			com.origin.client.client.waypoints.WaypointHud.render(g);
		} catch (Throwable t) {
			// must never take the HUD down — but log the FIRST failure so a broken
			// overlay is visible in the log instead of silently absent on screen
			if (!waypointHudWarned) {
				waypointHudWarned = true;
				com.origin.client.OriginClient.LOGGER.warn("Origin: waypoint HUD overlay failed", t);
			}
		}
	}

	private static boolean waypointHudWarned = false;
}
