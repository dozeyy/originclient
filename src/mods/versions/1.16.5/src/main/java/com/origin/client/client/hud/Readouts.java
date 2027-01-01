package com.origin.client.client.hud;

import com.origin.client.client.OriginClientMod;
import com.origin.client.client.gui.Motion;
import com.origin.client.client.gui.OriginColorPicker;
import com.origin.client.client.gui.OriginUi;
import com.origin.client.client.mods.CombatStats;
import com.origin.client.client.mods.ItemCounter;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.mods.PingSampler;
import com.origin.client.client.mods.Stopwatch;
import com.origin.client.client.waypoints.Waypoints;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import com.origin.client.client.gui.Gfx;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.io.InputStream;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// The Lunar-parity HUD readouts (batch 1): Clock, Stopwatch, Day Counter, Ping,
// Memory Usage, Saturation HUD, Pack Display, Item Counter, Direction HUD,
// Combo Counter and Reach Display. Registered into HudElements.ALL (so the HUD
// editor drags them like every other element) by HudElements' static block.
//
// Kept out of HudElements.java only for size: the shape is identical -- a
// content builder used by BOTH measure() and render(), options read live from
// Mods every frame, and the same sizing rule (the box is what's shown now).
// Every text readout draws through textBox(), which is where the shared
// textReadout() option block from Mods (shadow / brackets / background /
// border + colours) is honoured, so all of them behave the same.
//
// 1.16.5 port: drawn through the Gfx PoseStack shim; literal text is a
// TextComponent (Component.literal is 1.19+); resource-pack icons are read with
// PackResources.getRootResource -> InputStream (the IoSupplier form is 1.19.3+).
final class Readouts {
	private Readouts() {
	}

	static void register() {
		// Default spots: hud/HudLayout (the one layout table for every version).
		textElement("clock", "Clock", HudPos.ofDefault("clock"), Readouts::clockText);
		textElement("stopwatch", "Stopwatch", HudPos.ofDefault("stopwatch"), Readouts::stopwatchText);
		textElement("daycounter", "Day Counter", HudPos.ofDefault("daycounter"), Readouts::dayText);
		textElement("ping", "Ping", HudPos.ofDefault("ping"), Readouts::pingText);
		textElement("memory", "Memory", HudPos.ofDefault("memory"), Readouts::memoryText);
		textElement("combo", "Combo", HudPos.ofDefault("combo"), Readouts::comboText);
		textElement("reach", "Reach", HudPos.ofDefault("reach"), Readouts::reachText);

		HudElements.add("saturationhud", "saturation", "Saturation", HudPos.ofDefault("saturationhud"),
				mc -> Mods.bool("saturation", "showHud") ? textSize(mc, "saturation", saturationText(mc)) : new int[]{0, 0},
				(g, mc, w, h) -> {
					if (Mods.bool("saturation", "showHud")) {
						textBox(g, mc, "saturation", saturationText(mc), w, h);
					}
				});

		HudElements.add("packdisplay", "packdisplay", "Pack Display", HudPos.ofDefault("packdisplay"),
				Readouts::packSize, Readouts::renderPacks);

		HudElements.add("itemcounter", "itemcounter", "Item Counter", HudPos.ofDefault("itemcounter"),
				Readouts::itemCounterSize, Readouts::renderItemCounter);

		// Default just below one boss bar (Boss Bar: y 3, 14 tall), never on top of it.
		HudElements.add("directionhud", "directionhud", "Direction", HudPos.ofDefault("directionhud"),
				mc -> new int[]{dirWidth(), DIR_H}, Readouts::renderDirection);
	}

	// ---- shared text readout -------------------------------------------------

	/** A readout's text split into a label part (Text Color) and a value part that
	 *  may carry its own colour (Ping's dynamic colour, Memory's usage colour).
	 *  valueColor 0 = use the Text Color too. null text = draw nothing. */
	// Java 8 has no records: a final value class with the same canonical
	// constructor, accessors and equals/hashCode the record had.
	static final class Line {
		private final String label;
		private final String value;
		private final int valueColor;

		Line(String label, String value, int valueColor) {
			this.label = label;
			this.value = value;
			this.valueColor = valueColor;
		}

		public String label() {
			return label;
		}

		public String value() {
			return value;
		}

		public int valueColor() {
			return valueColor;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof Line)) {
				return false;
			}
			Line other = (Line) obj;
			return java.util.Objects.equals(this.label, other.label)
					&& java.util.Objects.equals(this.value, other.value)
					&& this.valueColor == other.valueColor;
		}

		@Override
		public int hashCode() {
			return java.util.Objects.hash(label, value, valueColor);
		}

		static Line of(String text) {
			return new Line(text, "", 0);
		}

		String full() {
			return label + value;
		}
	}

	private interface LineSource {
		Line line(Minecraft mc);
	}

	private static void textElement(String modId, String label, HudPos def, LineSource src) {
		// measure always runs right before render (HUD pass, HUD editor, Mod Menu preview),
		// so render draws the Line measure just built instead of building it a second time
		// every frame. Cleared first: a measure that throws leaves nothing to draw.
		Line[] last = new Line[1];
		HudElements.add(modId, modId, label, def, mc -> {
			last[0] = null;
			Line l = src.line(mc);
			last[0] = l;
			return l == null ? new int[]{0, 0} : textSize(mc, modId, l.full());
		}, (g, mc, w, h) -> {
			Line l = last[0];
			if (l != null) {
				textBox(g, mc, modId, l, w, h);
			}
		});
	}

	private static String bracketed(String modId, String s) {
		return Mods.bool(modId, "showBrackets") ? "[" + s + "]" : s;
	}

	static int[] textSize(Minecraft mc, String modId, String text) {
		return new int[]{mc.font.width(bracketed(modId, text)) + 2, 11};
	}

	static void textBox(Gfx g, Minecraft mc, String modId, String text, int w, int h) {
		textBox(g, mc, modId, Line.of(text), w, h);
	}

	/** Background / border, then "[label value]" with each part in its colour. */
	static void textBox(Gfx g, Minecraft mc, String modId, Line line, int w, int h) {
		panel(g, modId, w, h);
		boolean shadow = Mods.bool(modId, "textShadow");
		int color = OriginColorPicker.liveColor(modId, "color");
		int x = 1;
		boolean brackets = Mods.bool(modId, "showBrackets");
		int bracketColor = Mods.hasOption(modId, "bracketColor") ? OriginColorPicker.liveColor(modId, "bracketColor") : color;
		if (brackets) {
			g.drawString(mc.font, "[", x, 1, bracketColor, shadow);
			x += mc.font.width("[");
		}
		g.drawString(mc.font, line.label(), x, 1, color, shadow);
		x += mc.font.width(line.label());
		if (!line.value().isEmpty()) {
			g.drawString(mc.font, line.value(), x, 1, line.valueColor() != 0 ? line.valueColor() : color, shadow);
			x += mc.font.width(line.value());
		}
		if (brackets) {
			g.drawString(mc.font, "]", x, 1, bracketColor, shadow);
		}
	}

	/** The mod's Show Background fill + optional Border, sized to the content box. */
	private static void panel(Gfx g, String modId, int w, int h) {
		boolean bg = Mods.bool(modId, "showBackground");
		boolean border = Mods.hasOption(modId, "border") && Mods.bool(modId, "border");
		if (bg || border) {
			OriginUi.panel(g, -3, -3, w + 6, h + 6, 5,
					bg ? OriginColorPicker.liveColor(modId, "bgColor") : 0,
					border ? OriginColorPicker.liveColor(modId, "borderColor") : 0);
		}
	}

	// ---- number text --------------------------------------------------------------

	// Hand-rolled instead of String.format: readouts are rebuilt every frame, and
	// String.format parses its pattern and builds a Formatter on every call.
	static String pad2(int v) {
		return v >= 0 && v < 10 ? "0" + v : Integer.toString(v);
	}

	/** {@code v} with exactly 1 or 2 decimals, rounded to nearest, Locale.ROOT style ("2.95"). */
	static String fixed(double v, int places) {
		long scale = places == 1 ? 10 : 100;
		long n = Math.round(Math.abs(v) * scale);
		long frac = n % scale;
		String sign = v < 0 && n != 0 ? "-" : "";
		String digits = places == 2 && frac < 10 ? "0" + frac : Long.toString(frac);
		return sign + (n / scale) + "." + digits;
	}

	// ---- content builders ----------------------------------------------------

	private static Line clockText(Minecraft mc) {
		LocalTime t = LocalTime.now();
		boolean secs = Mods.bool("clock", "showSeconds");
		String s;
		if (Mods.bool("clock", "militaryTime")) {
			s = secs ? pad2(t.getHour()) + ":" + pad2(t.getMinute()) + ":" + pad2(t.getSecond())
					: pad2(t.getHour()) + ":" + pad2(t.getMinute());
		} else {
			int h12 = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
			s = secs ? h12 + ":" + pad2(t.getMinute()) + ":" + pad2(t.getSecond())
					: h12 + ":" + pad2(t.getMinute());
			if (Mods.bool("clock", "showAmPm")) {
				s += t.getHour() < 12 ? " AM" : " PM";
			}
		}
		return Line.of(s);
	}

	private static Line stopwatchText(Minecraft mc) {
		if (Mods.bool("stopwatch", "hideWhenStopped") && !Stopwatch.running() && !HudElements.editorPreview) {
			return null;
		}
		return Line.of(Stopwatch.format(Stopwatch.elapsedMs(), Mods.bool("stopwatch", "showMillis")));
	}

	private static Line dayText(Minecraft mc) {
		if (mc.level == null) {
			return Line.of("Day 0");
		}
		// Read the level DATA, not Level.getDayTime(): the Time Changer mod
		// overrides the latter client-side, and the day must not follow it.
		net.minecraft.world.level.storage.LevelData data = mc.level.getLevelData();
		long ticks = Mods.bool("daycounter", "useWorldTime") ? data.getDayTime() : data.getGameTime();
		return Line.of("Day " + Math.max(0, ticks / 24000L));
	}

	private static Line pingText(Minecraft mc) {
		int avg = PingSampler.average();
		if (avg < 0) {
			if (!HudElements.editorPreview) {
				return null;   // not connected yet: no box at all
			}
			avg = 42;
		}
		String label = Mods.bool("ping", "showPrefix") ? "Ping: " : "";
		String value = avg + (Mods.bool("ping", "showMs") ? "ms" : "");
		int col = 0;
		if (Mods.bool("ping", "spikeDetection") && PingSampler.spike() >= Mods.num("ping", "largeSpike")) {
			col = OriginColorPicker.liveColor("ping", "largeSpikeColor");
		} else if (Mods.bool("ping", "spikeDetection") && PingSampler.spike() >= Mods.num("ping", "mediumSpike")) {
			col = OriginColorPicker.liveColor("ping", "mediumSpikeColor");
		} else if (Mods.bool("ping", "dynamicColor")) {
			col = OriginColorPicker.liveColor("ping", avg <= 50 ? "lowColor" : avg <= 100 ? "mediumColor"
					: avg <= 200 ? "highColor" : "extremeColor");
		}
		return new Line(label, value, col);
	}

	private static Line memoryText(Minecraft mc) {
		Runtime rt = Runtime.getRuntime();
		long max = rt.maxMemory();
		long used = rt.totalMemory() - rt.freeMemory();
		int pct = (int) Math.round(used * 100.0 / Math.max(1, max));
		String abs = (used >> 20) + "/" + (max >> 20) + "MB";
		String value;
		switch (Mods.mode("memory", "displayMode")) {
			case "Used / Max": value = abs; break;
			case "Both": value = pct + "% " + abs; break;
			default: value = pct + "%"; break;
		}
		int col = 0;
		if (Mods.bool("memory", "colorByUsage")) {
			col = OriginColorPicker.liveColor("memory", pct < 50 ? "lowColor" : pct <= 80 ? "mediumColor" : "highColor");
		}
		return new Line("Mem: ", value, col);
	}

	private static Line comboText(Minecraft mc) {
		int c = CombatStats.combo;
		if (c == 0 && Mods.bool("combo", "hideZero") && !HudElements.editorPreview) {
			return null;
		}
		return Line.of(Mods.bool("combo", "reverseOrder") ? c + " Combo" : "Combo: " + c);
	}

	private static Line reachText(Minecraft mc) {
		double r = CombatStats.lastReach;
		if (r <= 0 && Mods.bool("reach", "hideZero") && !HudElements.editorPreview) {
			return null;
		}
		String v = fixed(r, 2);
		return Line.of(Mods.bool("reach", "reverseOrder") ? v + " blocks" : "Reach: " + v);
	}

	private static String saturationText(Minecraft mc) {
		float sat = mc.player != null ? mc.player.getFoodData().getSaturationLevel() : 5f;
		return "Saturation: " + fixed(sat, 1);
	}

	// ---- Pack Display ---------------------------------------------------------

	private static final ResourceLocation UNKNOWN_PACK = new ResourceLocation("textures/misc/unknown_pack.png");
	/** pack id -> its registered icon texture (UNKNOWN_PACK when it has none). */
	private static final Map<String, ResourceLocation> PACK_ICONS = new HashMap<>();

	// Java 8 has no records: a final value class with the same canonical
	// constructor, accessors and equals/hashCode the record had.
	private static final class PackRow {
		private final String name;
		private final List<FormattedCharSequence> desc;
		private final ResourceLocation icon;

		private PackRow(String name, List<FormattedCharSequence> desc, ResourceLocation icon) {
			this.name = name;
			this.desc = desc;
			this.icon = icon;
		}

		public String name() {
			return name;
		}

		public List<FormattedCharSequence> desc() {
			return desc;
		}

		public ResourceLocation icon() {
			return icon;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof PackRow)) {
				return false;
			}
			PackRow other = (PackRow) obj;
			return java.util.Objects.equals(this.name, other.name)
					&& java.util.Objects.equals(this.desc, other.desc)
					&& java.util.Objects.equals(this.icon, other.icon);
		}

		@Override
		public int hashCode() {
			return java.util.Objects.hash(name, desc, icon);
		}
	}

	/** Rows cache: built from this exact selected-pack list with these option bits. PackRepository
	 *  swaps in a NEW list on every pack change and every resource reload (setSelected / reload,
	 *  javap), so list identity is the change signal. Building the rows (description wrap, name
	 *  regex, icon load) used to run twice a frame; now it runs only when something changed. */
	private static java.util.Collection<Pack> rowsSelected = null;
	private static int rowsFlags = -1;
	private static List<PackRow> rowsCache = null;

	private static List<PackRow> packRows(Minecraft mc) {
		java.util.Collection<Pack> selected = mc.getResourcePackRepository().getSelectedPacks();
		int flags = (Mods.bool("packdisplay", "showAllPacks") ? 1 : 0)
				| (Mods.bool("packdisplay", "packIcon") ? 2 : 0)
				| (Mods.bool("packdisplay", "packDescription") ? 4 : 0)
				| (Mods.bool("packdisplay", "packExtension") ? 8 : 0)
				| (Mods.bool("packdisplay", "keepStrikethrough") ? 16 : 0)
				| (Mods.bool("packdisplay", "keepObfuscated") ? 32 : 0);
		if (selected != rowsSelected) {
			// A pack change or reload: a cached pack.png may be stale (an edited or swapped
			// pack under the same id), so the icons are released and read again.
			releasePackIcons(mc);
		}
		if (rowsCache == null || selected != rowsSelected || flags != rowsFlags) {
			rowsCache = buildPackRows(mc, selected);
			rowsSelected = selected;
			rowsFlags = flags;
		}
		return rowsCache;
	}

	/** Frees every cached pack icon texture and forgets it, so the next draw reads pack.png again. */
	private static void releasePackIcons(Minecraft mc) {
		for (ResourceLocation loc : PACK_ICONS.values()) {
			if (loc != UNKNOWN_PACK) {
				mc.getTextureManager().release(loc);
			}
		}
		PACK_ICONS.clear();
	}

	/** The packs to show: the top-most enabled pack, or every one (top first).
	 *  Required packs (vanilla, Fabric's mod resources) are never listed. */
	private static List<PackRow> buildPackRows(Minecraft mc, java.util.Collection<Pack> selected) {
		List<Pack> chosen = new ArrayList<>();
		for (Pack p : selected) {
			if (!p.isRequired()) {
				chosen.add(p);
			}
		}
		java.util.Collections.reverse(chosen);   // selected order is bottom -> top
		if (!Mods.bool("packdisplay", "showAllPacks") && chosen.size() > 1) {
			chosen = chosen.subList(0, 1);
		}
		boolean icon = Mods.bool("packdisplay", "packIcon");
		boolean desc = Mods.bool("packdisplay", "packDescription");
		List<PackRow> rows = new ArrayList<>();
		for (Pack p : chosen) {
			rows.add(new PackRow(packName(p), desc ? mc.font.split(p.getDescription(), 160) : java.util.Collections.emptyList(),
					icon ? packIcon(mc, p) : null));
		}
		if (rows.isEmpty()) {
			rows.add(new PackRow("Default", java.util.Collections.emptyList(), icon ? UNKNOWN_PACK : null));
		}
		return rows;
	}

	/** A pack's display name: file packs are titled by their file name, so the
	 *  extension and any legacy formatting codes in that name come through here. */
	private static String packName(Pack p) {
		String n = p.getTitle().getString();
		if (!Mods.bool("packdisplay", "packExtension") && n.toLowerCase(Locale.ROOT).endsWith(".zip")) {
			n = n.substring(0, n.length() - 4);
		}
		if (!Mods.bool("packdisplay", "keepStrikethrough")) {
			n = n.replaceAll("(?i)§m", "");
		}
		if (!Mods.bool("packdisplay", "keepObfuscated")) {
			n = n.replaceAll("(?i)§k", "");
		}
		return n;
	}

	/** Loads a pack's pack.png once, the way vanilla's pack screen does. */
	private static ResourceLocation packIcon(Minecraft mc, Pack p) {
		ResourceLocation cached = PACK_ICONS.get(p.getId());
		if (cached != null) {
			return cached;
		}
		ResourceLocation loc = UNKNOWN_PACK;
		try (PackResources res = p.open(); InputStream in = res.getRootResource("pack.png")) {
			if (in != null) {
				NativeImage img = NativeImage.read(in);
				String safe = Integer.toHexString(p.getId().hashCode());
				loc = new ResourceLocation("originclient", "pack_display/" + safe);
				mc.getTextureManager().register(loc, new DynamicTexture(img));
			}
		} catch (Throwable t) {
			loc = UNKNOWN_PACK;
		}
		PACK_ICONS.put(p.getId(), loc);
		return loc;
	}

	private static int packRowHeight(PackRow r) {
		int text = 10 + r.desc().size() * 9;
		return Math.max(r.icon() != null ? 18 : 0, text);
	}

	private static int[] packSize(Minecraft mc) {
		int w = 1, h = 0;
		for (PackRow r : packRows(mc)) {
			int tw = mc.font.width(bracketed("packdisplay", r.name()));
			for (FormattedCharSequence d : r.desc()) {
				tw = Math.max(tw, mc.font.width(d));
			}
			w = Math.max(w, (r.icon() != null ? 20 : 0) + tw + 2);
			h += packRowHeight(r) + 2;
		}
		return new int[]{w, Math.max(11, h - 2)};
	}

	private static void renderPacks(Gfx g, Minecraft mc, int w, int h) {
		panel(g, "packdisplay", w, h);
		boolean shadow = Mods.bool("packdisplay", "textShadow");
		int color = OriginColorPicker.liveColor("packdisplay", "color");
		int y = 0;
		for (PackRow r : packRows(mc)) {
			int rh = packRowHeight(r);
			int x = 0;
			if (r.icon() != null) {
				g.blit(r.icon(), 0, y + (rh - 16) / 2, 0f, 0f, 16, 16, 16, 16);
				x = 20;
			}
			int textH = 10 + r.desc().size() * 9;
			int ty = y + (rh - textH) / 2 + 1;
			// The pack name goes through the same bracket/colour path as every
			// readout; its own legacy codes (colours, bold, ...) still apply.
			com.mojang.blaze3d.vertex.PoseStack p = g.pose();
			p.pushPose();
			p.translate(x, ty - 1, 0);
			textBoxNoPanel(g, mc, "packdisplay", r.name());
			p.popPose();
			int dy = ty + 10;
			for (FormattedCharSequence d : r.desc()) {
				g.drawString(mc.font, d, x + 1, dy, color, shadow);
				dy += 9;
			}
			y += rh + 2;
		}
	}

	private static void textBoxNoPanel(Gfx g, Minecraft mc, String modId, String text) {
		boolean shadow = Mods.bool(modId, "textShadow");
		int color = OriginColorPicker.liveColor(modId, "color");
		int bracketColor = OriginColorPicker.liveColor(modId, "bracketColor");
		boolean brackets = Mods.bool(modId, "showBrackets");
		int x = 1;
		if (brackets) {
			g.drawString(mc.font, "[", x, 1, bracketColor, shadow);
			x += mc.font.width("[");
		}
		g.drawString(mc.font, text, x, 1, color, shadow);
		x += mc.font.width(text);
		if (brackets) {
			g.drawString(mc.font, "]", x, 1, bracketColor, shadow);
		}
	}

	// ---- Item Counter ----------------------------------------------------------

	// Java 8 has no records: a final value class with the same canonical
	// constructor, accessors and equals/hashCode the record had.
	private static final class Counted {
		private final ItemStack icon;
		private final String text;

		private Counted(ItemStack icon, String text) {
			this.icon = icon;
			this.text = text;
		}

		public ItemStack icon() {
			return icon;
		}

		public String text() {
			return text;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof Counted)) {
				return false;
			}
			Counted other = (Counted) obj;
			return java.util.Objects.equals(this.icon, other.icon)
					&& java.util.Objects.equals(this.text, other.text);
		}

		@Override
		public int hashCode() {
			return java.util.Objects.hash(icon, text);
		}
	}

	private static List<Counted> counted(Minecraft mc) {
		List<Counted> out = new ArrayList<>();
		boolean hideZero = Mods.bool("itemcounter", "hideZero") && !HudElements.editorPreview;
		for (ItemCounter.Entry e : ItemCounter.selected()) {
			int n = mc.player != null ? ItemCounter.count(mc.player.inventory, e) : 0;
			if (n == 0 && hideZero) {
				continue;
			}
			out.add(new Counted(new ItemStack(e.icon()), String.valueOf(n)));
		}
		return out;
	}

	private static final int IC_GAP = 4;   // space between separate (ungrouped) boxes

	private static int cellWidth(Minecraft mc, Counted c) {
		return 18 + mc.font.width(c.text()) + 1;
	}

	// The counts itemCounterSize just built; renderItemCounter draws these instead of
	// walking the inventory again (measure always runs right before render).
	private static List<Counted> lastCounted;

	private static int[] itemCounterSize(Minecraft mc) {
		lastCounted = null;
		List<Counted> list = counted(mc);
		lastCounted = list;
		if (list.isEmpty()) {
			return new int[]{0, 0};
		}
		boolean vertical = !Mods.mode("itemcounter", "listMode").equals("Horizontal");
		int gap = Mods.bool("itemcounter", "grouped") ? 2 : IC_GAP + 6;
		int w = 0, h = 0;
		for (Counted c : list) {
			int cw = cellWidth(mc, c);
			if (vertical) {
				w = Math.max(w, cw);
				h += 16 + gap;
			} else {
				w += cw + gap;
				h = 16;
			}
		}
		return vertical ? new int[]{w, h - gap} : new int[]{w - gap, h};
	}

	private static void renderItemCounter(Gfx g, Minecraft mc, int w, int h) {
		List<Counted> list = lastCounted;
		if (list == null || list.isEmpty()) {
			return;
		}
		boolean grouped = Mods.bool("itemcounter", "grouped");
		boolean vertical = !Mods.mode("itemcounter", "listMode").equals("Horizontal");
		boolean shadow = Mods.bool("itemcounter", "textShadow");
		int color = OriginColorPicker.liveColor("itemcounter", "color");
		int gap = grouped ? 2 : IC_GAP + 6;
		if (grouped) {
			panel(g, "itemcounter", w, h);
		}
		int x = 0, y = 0;
		for (Counted c : list) {
			int cw = vertical ? w : cellWidth(mc, c);
			if (!grouped) {
				com.mojang.blaze3d.vertex.PoseStack p = g.pose();
				p.pushPose();
				p.translate(x, y, 0);
				panel(g, "itemcounter", cw, 16);
				p.popPose();
			}
			g.renderItem(c.icon(), x, y);
			g.drawString(mc.font, c.text(), x + 18, y + 4, color, shadow);
			if (vertical) {
				y += 16 + gap;
			} else {
				x += cw + gap;
			}
		}
	}

	// ---- Direction HUD --------------------------------------------------------
	// A horizontal compass strip. Heading is compass degrees (0 = north,
	// clockwise); Minecraft yaw 0 faces south, so heading = yaw + 180. The strip
	// spans DIR_FOV degrees across its width, centred on where you face.

	private static final int DIR_H = 25;
	private static final double DIR_FOV = 180.0;
	private static final com.mojang.math.Vector4f SCALE = new com.mojang.math.Vector4f();

	/** The pose's x scale: this era's Matrix4f keeps m00 to itself. */
	private static float scaleX(com.mojang.math.Matrix4f pose) {
		SCALE.set(1f, 0f, 0f, 0f);
		SCALE.transform(pose);
		return SCALE.x();
	}

	private static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

	private static int dirWidth() {
		return (int) Math.max(100, Math.min(300, Mods.num("directionhud", "width")));
	}

	private static void renderDirection(Gfx g, Minecraft mc, int w, int h) {
		if (mc.player == null) {
			return;
		}
		if (OriginClientMod.tabListVisible && !Mods.bool("directionhud", "showWithTab") && !HudElements.editorPreview) {
			return;
		}
		panel(g, "directionhud", w, h);
		boolean shadow = Mods.bool("directionhud", "textShadow");
		boolean bold = Mods.bool("directionhud", "boldDirections");
		int dirColor = OriginColorPicker.liveColor("directionhud", "directionColor");
		int markerColor = OriginColorPicker.liveColor("directionhud", "markerColor");
		double heading = Mth.positiveModulo(mc.player.yRot + 180.0, 360.0);
		double ppd = w / DIR_FOV;
		double mid = w / 2.0;
		int cx = (int) Math.round(mid);
		// The strip slides by real screen pixels, not GUI pixels (at GUI scale 4 a slow turn jumped 4 px at a time).
		com.mojang.blaze3d.vertex.PoseStack pose = g.pose();
		double px = mc.getWindow().getGuiScale() * scaleX(pose.last().pose());
		float at = 0;   // how far the pose has been moved along the strip (moved back below; no push to leak)

		// minor ticks every 15 degrees, letters every 45
		for (int a = 0; a < 360; a += 15) {
			double dx = Mth.wrapDegrees(a - heading) * ppd;
			if (Math.abs(dx) > mid - 1) {
				continue;
			}
			int alpha = edgeAlpha(dx, mid);
			float x = Motion.snap(cx + dx, px);
			pose.translate(x - at, 0, 0);
			at = x;
			if (a % 45 == 0) {
				String label = POINTS[a / 45];
				boolean cardinal = a % 90 == 0;
				int col = withAlpha(dirColor, cardinal ? alpha : alpha * 3 / 4);
				if (((col >>> 24) & 0xFF) < 8) {
					continue;
				}
				Component c = bold && cardinal ? new TextComponent(label).withStyle(ChatFormatting.BOLD) : new TextComponent(label);
				g.drawString(mc.font, c, -(mc.font.width(c) / 2), 4, col, shadow);
			} else {
				g.fill(0, 9, 1, 12, withAlpha(dirColor, alpha / 2));
			}
		}

		// waypoints in this dimension, as coloured dots on the strip
		if (Mods.bool("directionhud", "showWaypoints") && Mods.on("waypoints")) {
			String dim = Waypoints.currentDim();
			// where you are this frame, not at the last tick: the dots moved 20 times a second while walking
			float partial = com.origin.client.client.render.FramePartial.get();
			double mx = Mth.lerp(partial, mc.player.xo, mc.player.getX());
			double mz = Mth.lerp(partial, mc.player.zo, mc.player.getZ());
			for (Waypoints.Waypoint wp : Waypoints.all()) {
				if (!wp.enabled || !dim.equals(wp.dimension)) {
					continue;
				}
				double ddx = wp.x + 0.5 - mx;
				double ddz = wp.z + 0.5 - mz;
				double bearing = Math.toDegrees(Math.atan2(ddx, -ddz));
				double dx = Mth.wrapDegrees(bearing - heading) * ppd;
				if (Math.abs(dx) > mid - 2) {
					continue;
				}
				float x = Motion.snap(cx + dx, px);
				pose.translate(x - at, 0, 0);
				at = x;
				g.fill(-2, 13, 2, 17, withAlpha(0xFF000000, edgeAlpha(dx, mid) * 3 / 4));
				// the marker colour, as on the in-world diamond and the Locator Bar gem (MAP-4)
				g.fill(-1, 14, 1, 16, withAlpha(wp.iconColor, edgeAlpha(dx, mid)));
			}
		}

		pose.translate(-at, 0, 0);

		if (Mods.bool("directionhud", "showMarker")) {
			// a small downward notch at the top edge, pointing at your heading
			g.fill(cx - 2, 0, cx + 3, 1, markerColor);
			g.fill(cx - 1, 1, cx + 2, 2, markerColor);
			g.fill(cx, 2, cx + 1, 3, markerColor);
		}
		if (Mods.bool("directionhud", "showMarkerValue")) {
			String v = String.valueOf((int) Math.round(heading) % 360);
			g.drawString(mc.font, v, cx - mc.font.width(v) / 2 + 1, 16, markerColor, shadow);
		}
	}

	/** Labels fade out over the outer 15% of the strip on each side. */
	private static int edgeAlpha(double dx, double mid) {
		double t = (mid - Math.abs(dx)) / Math.max(1.0, mid * 0.15);
		return (int) Math.round(255 * Math.max(0.0, Math.min(1.0, t)));
	}

	private static int withAlpha(int argb, int alpha) {
		int a = ((argb >>> 24) & 0xFF) * Math.max(0, Math.min(255, alpha)) / 255;
		return (a << 24) | (argb & 0xFFFFFF);
	}
}
