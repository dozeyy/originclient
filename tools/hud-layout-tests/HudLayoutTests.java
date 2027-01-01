import com.origin.client.client.hud.HudLayout;
import com.origin.client.client.hud.ToastBand;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The default HUD layout (hud/HudLayout) keeps every HUD piece in its own spot (Will, 2026-11-03: "Yes, no
 * overlaps"). Run by run.py, which passes every element id the live modules register.
 *
 * The game can't run here, so each piece has a PLANNED size: what it measures in game with Origin's starter
 * settings (default-mods-config.json) and its widest everyday content, in GUI px at scale 1, plus the 3 px
 * backing panel its renderer draws around the box when Show Background is on. Text widths use Minecraft's
 * default font advances (most glyphs 6, "i.:,;|!" 2, "l" 3, "It[] " 4, "fk<>()" 5). When a piece's measure()
 * or starter settings change, change its size here. The real frames are the dev-shots `hud_readouts` shot.
 *
 * Checked at 1366x768 and 1920x1080 with Minecraft's auto GUI scale (455x256, 480x270 GUI px) and at GUI
 * 640x360, 683x384, 960x540: no two pieces overlap, and none sits on the chat (320 px wide, its 90 px of
 * lines ending 40 px above the bottom), the hotbar group (hotbar, offhand slot, hearts/food rows) or a
 * toast (160 x 32, top right; see UNDER_TOAST).
 * Allowed: pieces that are never on screen together (CONTEXTS), and the few listed in AUTO_SCALE_CHAT that
 * reach into the chat area at the auto GUI scale only (no free space left there; see HudLayout's plan).
 * Everything is checked once with Armor Status in its classic look and once per spot of its Hotbar Slots look
 * ("armorslots", which replaces "armorhud"); SLOTS_AUTO_SCALE lists the few pairs that can't both fit then.
 */
public final class HudLayoutTests {
	private static int failures;

	private static void fail(String what) {
		System.out.println("FAIL " + what);
		failures++;
	}

	// ---- planned sizes -------------------------------------------------------------------------------------

	static int fw(String s) {
		int w = 0;
		for (char c : s.toCharArray()) {
			if ("!,.:;|'i".indexOf(c) >= 0) {
				w += 2;
			} else if ("l`".indexOf(c) >= 0) {
				w += 3;
			} else if ("It[] ".indexOf(c) >= 0) {
				w += 4;
			} else if ("fk<>(){}\"*".indexOf(c) >= 0) {
				w += 5;
			} else {
				w += 6;
			}
		}
		return w;
	}

	/** One piece: planned box w x h, backing margin m, and the context it shows in. */
	static final class Plan {
		final String id;
		final double w, h, m;
		final char context;

		Plan(String id, double w, double h, double m, char context) {
			this.id = id;
			this.w = w;
			this.h = h;
			this.m = m;
			this.context = context;
		}
	}

	// Contexts: E everyday (any world), V a scoreboard sidebar (servers), S singleplayer only (the Minimap
	// measures 0x0 on servers), B a Hypixel Bed Wars game only, P near a nether portal (none in Bed Wars),
	// X situational but in any world (party, item counter), T vanilla's own title slot (a few seconds when a
	// server sends a title; hidden in Edit HUD by default): not checked, nothing can avoid the screen centre.
	// H the separate Locator Bar: it is part of the hotbar group by design (only checked against pieces).
	static final String[] NEVER_TOGETHER = {"SV", "SB", "PB"};

	static final Map<String, Plan> PLAN = new LinkedHashMap<String, Plan>();

	static void plan(String id, double w, double h, double m, char context) {
		PLAN.put(id, new Plan(id, w, h, m, context));
	}

	/** Readouts.textSize: text + 2 wide, 11 tall, backing on by default (textReadout's Show Background). */
	static void text(String id, String widest) {
		plan(id, fw(widest) + 2, 11, 3, 'E');
	}

	static {
		plan("fps", fw("999 FPS") + 2, 11, 0, 'E');                 // starter config: no background
		plan("cps", (fw("12 | 10") + 2) * 0.5, 11 * 0.5, 0, 'E');    // its own Scale 0.5 (x HudLayout scale 2)
		plan("coords", fw("XYZ: -1234 / 64 / -1234") + 2, 12, 0, 'E'); // starter: one Horizontal line
		plan("keystrokes", 70 * 0.99, 78 * 0.99, 0, 'E');           // 70 x (64 + spacebar 10 + 4) x scale 1.1 x box 0.9
		plan("armorhud", 19 + 34, 5 * 19, 0, 'E');                  // Vertical, durability Right: 4 armour + held item
		plan("armorslots", 82, 32, 0, 'E');                         // 4 hotbar cells + the row of numbers (instead of armorhud)
		plan("serveraddress", 15 + fw("Singleplayer") + 2, 13, 3, 'E');
		plan("potionhud", 22 + fw("Fire Resistance 9:28"), 2 * 20, 0, 'E'); // two effects (the Edit HUD sample)
		text("clock", "12:59 PM");
		text("stopwatch", "12:34.56");
		text("daycounter", "Day 1234");
		text("ping", "Ping: 142ms");
		text("memory", "Mem: 100%");
		text("combo", "Combo: 12");
		text("reach", "Reach: 3.00");
		text("saturationhud", "Saturation: 5.0");
		plan("packdisplay", 20 + fw("Faithful 32x") + 2, 18, 3, 'E'); // icon row 18 tall; a much longer name reaches the offhand slot
		plan("sprintstate", fw("Sprint (Toggled)"), 10, 0, 'E');
		plan("bossbar", 182, 14, 0, 'E');                            // BossBarHud W x H, one bar
		plan("directionhud", 160, 25, 0, 'E');                       // Width option 160, DIR_H 25
		plan("cooldowns", 2 * 24, 32, 0, 'E');                       // two dials (the Edit HUD sample)
		plan("scoreboard", fw("Origin Network") + 6, 6 * 10 + 3, 0, 'V'); // the Edit HUD sample, 5 lines + title
		plan("minimap", 8 * 12, 8 * 12 + 3 + 10, 0, 'S');            // 8 x 12 px map + the coordinates line
		plan("bwresources", 18 + fw("64") + 1, 4 * 18 - 2, 3, 'B');
		plan("bwteammates", 8 + 3 + fw("Teammate12") + 30, 3 * 11 - 2, 3, 'B');
		plan("party", 130, 11 + 3 * 11 - 2, 3, 'X');
		plan("portalcalc", fw("Links to: your portal at 123 64 -456") + 2, 2 * 10 + 1, 3, 'P');
		plan("itemcounter", 40, 16 + 10 + 16, 0, 'X');               // two counted items, vertical
		plan("locatorbar", 182, 5, 0, 'H');
		plan("titles", 0, 0, 0, 'T');
	}

	// pieces a toast may cover for its few seconds: Server IP takes the top-right corner (see HudLayout); the
	// boss bar is vanilla's own spot (vanilla's toasts reach it at the auto GUI scale too), and the compass
	// under it is 160 px wide, so its right end meets a toast at 1366x768.
	static final java.util.List<String> UNDER_TOAST = java.util.Arrays.asList("serveraddress", "bossbar", "directionhud");

	// pieces allowed into the chat / hotbar area at the auto GUI scale only, and why: see HudLayout's plan
	static final String[] AUTO_SCALE_CHAT = {"party", "portalcalc", "bwteammates"};

	// With the Hotbar Slots look there are ~225 GUI px right of the hotbar's centre at the auto GUI scale: the
	// strip reaches the two lowest readouts of the corner column, and the Bed Wars resources (moved up for the
	// dials) touch the Item Counter's lower corner. All of these are opt-in mods; from 640x360 up they clear.
	static final String[] SLOTS_AUTO_SCALE = {"armorslots+combo", "armorslots+memory", "itemcounter+bwresources"};

	static boolean slotsAutoScale(String a, String b) {
		for (String s : SLOTS_AUTO_SCALE) {
			if (s.equals(a + "+" + b) || s.equals(b + "+" + a)) {
				return true;
			}
		}
		return false;
	}

	// ---- geometry ------------------------------------------------------------------------------------------

	/** slots = the armor strip's spot now, or null with Armor Status in its classic look. */
	static double[] rect(Plan p, int sw, int sh, double[] slots) {
		double[] s = HudLayout.spot(p.id);
		if (slots != null) {
			double[] aside = beside(p.id, slots, sw, sh);
			s = p.id.equals("armorslots") ? slots : aside != null ? aside : s;
		}
		double w = p.w * s[3], h = p.h * s[3];
		double x = HudLayout.left(p.id, (int) s[0], s[1], sw, w), y = HudLayout.top((int) s[0], s[2], sh, h);
		return new double[]{x - p.m, y - p.m, x + w + p.m, y + h + p.m};
	}

	/** Where a piece goes while the strip stands at slots = {anchor, dx, dy, scale}, or null = its usual spot. */
	static double[] beside(String id, double[] slots, int sw, int sh) {
		double w = 82 * slots[3], h = 32 * slots[3];
		return HudLayout.besideArmorSlots(id, HudLayout.left("armorslots", (int) slots[0], slots[1], sw, w),
				HudLayout.top((int) slots[0], slots[2], sh, h), w, h, sw, sh);
	}

	static boolean hit(double[] a, double[] b) {
		return a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];
	}

	static boolean neverTogether(char a, char b) {
		for (String pair : NEVER_TOGETHER) {
			if (pair.indexOf(a) >= 0 && pair.indexOf(b) >= 0 && a != b) {
				return true;
			}
		}
		return false;
	}

	static boolean autoScaleChat(String id) {
		for (String s : AUTO_SCALE_CHAT) {
			if (s.equals(id)) {
				return true;
			}
		}
		return false;
	}

	static String box(double[] r) {
		return String.format("[%.1f,%.1f %.1fx%.1f]", r[0], r[1], r[2] - r[0], r[3] - r[1]);
	}

	static void layout(int sw, int sh, boolean autoScale) {
		layout(sw, sh, autoScale, null, 0, 0);
		// the strip's three spots, each against what vanilla draws beside the hotbar then (centre + from..to)
		layout(sw, sh, autoScale, HudLayout.armorSlots(false, false), 91, 93);
		layout(sw, sh, autoScale, HudLayout.armorSlots(false, true), 97, 115);
		layout(sw, sh, autoScale, HudLayout.armorSlots(true, false), 91, 120);
	}

	static void layout(int sw, int sh, boolean autoScale, double[] slots, int from, int to) {
		Map<String, double[]> zones = new LinkedHashMap<String, double[]>();
		zones.put("chat", new double[]{0, sh - 130, 328, sh - 40});
		zones.put("hotbar", new double[]{sw / 2.0 - 91 - 29, sh - 59, sw / 2.0 + 91 + 2, sh});
		// right of the hotbar: the Hotbar attack indicator (+97..+115) or, left-handed, the offhand slot (+91..+120)
		zones.put("offhand / attack indicator", new double[]{sw / 2.0 + 91, sh - 23, sw / 2.0 + 120, sh});
		zones.put("toast", new double[]{sw - 160, 0, sw, 32});   // one vanilla toast (advancement, recipe, tutorial)
		List<Plan> ps = new ArrayList<Plan>();
		for (Plan p : PLAN.values()) {
			if (p.context != 'T' && !p.id.equals(slots == null ? "armorslots" : "armorhud")) {
				ps.add(p);
			}
		}
		String at = sw + "x" + sh + (slots == null ? "" : " armor strip at " + (int) slots[1]);
		for (int i = 0; i < ps.size(); i++) {
			Plan a = ps.get(i);
			double[] ra = rect(a, sw, sh, slots);   // left/top keep every box on screen, so only overlaps can fail
			for (int j = i + 1; j < ps.size(); j++) {
				Plan b = ps.get(j);
				if (neverTogether(a.context, b.context) || (slots != null && autoScale && slotsAutoScale(a.id, b.id))) {
					continue;
				}
				double[] rb = rect(b, sw, sh, slots);
				if (hit(ra, rb)) {
					fail(at + " " + a.id + " " + box(ra) + " overlaps " + b.id + " " + box(rb));
				}
			}
			if (a.context == 'H' || (autoScale && autoScaleChat(a.id))) {
				continue;
			}
			for (Map.Entry<String, double[]> z : zones.entrySet()) {
				if (z.getKey().equals("toast") && UNDER_TOAST.contains(a.id)) {
					continue;
				}
				double[] zone = z.getValue();
				if (a.id.equals("armorslots") && z.getKey().startsWith("offhand")) {
					zone = new double[]{sw / 2 + from, zone[1], sw / 2 + to, zone[3]};
				}
				if (hit(ra, zone)) {
					fail(at + " " + a.id + " " + box(ra) + " sits on the " + z.getKey());
				}
			}
		}
	}

	// ---- resolve: a player's spot is kept, an untouched old default moves -----------------------------------

	static void eq(String what, double[] want, double[] got) {
		if (want.length != got.length) {
			fail(what + ": length " + got.length);
			return;
		}
		for (int i = 0; i < want.length; i++) {
			if (want[i] != got[i]) {
				fail(what + ": want " + java.util.Arrays.toString(want) + ", got " + java.util.Arrays.toString(got));
				return;
			}
		}
	}

	static void resolveCases() {
		double[] clock = HudLayout.spot("clock");
		double[] d = {clock[0], clock[1], clock[2], clock[3], 0};
		eq("nothing stored -> default", d, HudLayout.resolve("clock", null, clock));
		eq("old code default -> new default", d, HudLayout.resolve("clock", new double[]{0, 6, 100, 1.0, 0}, clock));
		eq("old default, 4-value entry -> new default", d, HudLayout.resolve("clock", new double[]{0, 6, 100, 1.0}, clock));
		double[] moved = {2, -40.5, 77.25, 1.0, 0};
		eq("player's own spot kept", moved, HudLayout.resolve("clock", moved, clock));
		eq("old default + own scale and backing: placement moves, scale and backing kept",
				new double[]{clock[0], clock[1], clock[2], 1.35, 0.4},
				HudLayout.resolve("clock", new double[]{0, 6, 100, 1.35, 0.4}, clock));
		// the old starter config's entries (carried into every player's file on their first save)
		double[] ks = HudLayout.spot("keystrokes");
		eq("starter-config keystrokes -> new default", new double[]{ks[0], ks[1], ks[2], ks[3], 0},
				HudLayout.resolve("keystrokes", new double[]{0, 4, 82.56281957633308, 1.0, 0}, ks));
		double[] cps = HudLayout.spot("cps");
		eq("starter-config CPS (2.5x) -> new default incl. its scale", new double[]{cps[0], cps[1], cps[2], cps[3], 0},
				HudLayout.resolve("cps", new double[]{2, -4, 4, 2.5, 0}, cps));
		// another piece's old default is not this piece's
		double[] fps = HudLayout.spot("fps");
		eq("clock's old spot stored for fps is fps's own placement", new double[]{0, 6, 100, 1.0, 0},
				HudLayout.resolve("fps", new double[]{0, 6, 100, 1.0, 0}, fps));
		eq("unknown id keeps its stored spot", new double[]{1, 2, 3, 1.0, 0},
				HudLayout.resolve("nosuchpiece", new double[]{1, 2, 3, 1.0}, new double[]{0, 4, 4, 1.0}));
		// on-screen clamp and a damaged value
		if (HudLayout.left(2, 50, 400, 100) != 300 || HudLayout.top(0, Double.NaN, 300, 10) != 0) {
			fail("left/top clamp");
		}
		// Cooldowns grows rightwards: one dial or four, the left edge stays clear of the hotbar group
		double[] cd = HudLayout.spot("cooldowns");
		num("cooldowns: 1 dial left edge", 455 / 2.0 + cd[1], HudLayout.left("cooldowns", (int) cd[0], cd[1], 455, 24));
		num("cooldowns: 4 dials, same left edge", 455 / 2.0 + cd[1], HudLayout.left("cooldowns", (int) cd[0], cd[1], 455, 96));
		if (HudLayout.left("cooldowns", (int) cd[0], cd[1], 455, 24) < 455 / 2.0 + 120) {
			fail("cooldowns starts on the offhand slot / attack indicator");
		}
		num("cooldowns: still clamped on screen", 455 - 200, HudLayout.left("cooldowns", 7, 125, 455, 200));
		num("other centre pieces still centre", (455 - 100) / 2.0 + 10, HudLayout.left("clock", 1, 10, 455, 100));
		// a drop in the centre column turns back into the same left edge (the editor's setFromAbsolute)
		num("cooldowns: drop -> dx -> same x", 300, HudLayout.baseX("cooldowns", 1, 455, 48) + (300 - HudLayout.baseX("cooldowns", 1, 455, 48)));
		num("cooldowns: baseX is the screen centre", 455 / 2.0, HudLayout.baseX("cooldowns", 1, 455, 48));
		num("other pieces: baseX centres the box", (455 - 48) / 2.0, HudLayout.baseX("clock", 1, 455, 48));
		double[] cdNew = {cd[0], cd[1], cd[2], cd[3], 0};
		// Armor's hotbar slots: whole pixels beside the hotbar at any width, and a player's own spot wins over
		// every default that depends on what else is showing
		num("armorslots: lines up with the hotbar at an odd width", 227 + 98, HudLayout.left("armorslots", 7, 98, 455, 82));
		num("armorslots: on the hotbar's level", 256 - 32, HudLayout.top(7, HudLayout.spot("armorslots")[2], 256, 32));
		num("armorslots: a narrow screen keeps it on screen", 320 - 82, HudLayout.left("armorslots", 7, 98, 320, 82));
		num("armorslots: drop -> dx -> same x", 300, HudLayout.left("armorslots", 7, 300 - HudLayout.baseX("armorslots", 1, 455, 82), 455, 82));
		double[] own = {7, 130, -3, 1.0, 0};
		double[] usual = HudLayout.armorSlots(false, false);
		eq("cooldowns: the player's spot wins beside the armor strip", own, HudLayout.resolve("cooldowns", own, beside("cooldowns", usual, 455, 256)));
		eq("armorslots: the player's spot wins", own, HudLayout.resolve("armorslots", own, HudLayout.armorSlots(true, false)));
		if (beside("fps", usual, 455, 256) != null || beside("armorslots", usual, 455, 256) != null) {
			fail("only the listed pieces move for the armor strip");
		}
		// The strip nudged, raised or resized: Cooldowns is never under it, and the Bed Wars resources never under Cooldowns
		for (int[] screen : new int[][]{{455, 256}, {480, 270}, {640, 360}, {960, 540}}) {
			for (double scale = 0.5; scale <= 2.5; scale += 0.25) {
				for (int dx = 91; dx <= 240; dx++) {
					for (int dy = 0; dy >= -60; dy -= 3) {
						double[] at = {7, dx, dy, scale};
						double[] strip = rect(PLAN.get("armorslots"), screen[0], screen[1], at);
						double[] dials = rect(PLAN.get("cooldowns"), screen[0], screen[1], at);
						if (hit(strip, dials) || (beside("cooldowns", at, screen[0], screen[1]) != null
								&& hit(dials, rect(PLAN.get("bwresources"), screen[0], screen[1], at)))) {
							fail(screen[0] + "x" + screen[1] + " strip " + box(strip) + " scale " + scale + ": Cooldowns " + box(dials) + " overlaps");
							dy = -99;
							dx = 999;
						}
					}
				}
			}
		}
		if (beside("cooldowns", new double[]{0, 10, 10, 1}, 480, 270) != null) {
			fail("cooldowns: its usual spot is free again once the strip is somewhere else");
		}
		// Dropped along the bottom, the strip stays tied to the hotbar: a narrower GUI can't slide it over the
		// hotbar (a right-edge anchor did: dropped at 640 wide, it sat on the hotbar at 480)
		int col = HudLayout.column("armorslots", 320 + 98 + 41, 2, 640);
		double dropped = 320 + 98 - HudLayout.baseX("armorslots", col, 640, 82);
		num("armorslots: dropped at 640 wide, beside the hotbar at 480", 240 + 98, HudLayout.left("armorslots", 6 + col, dropped, 480, 82));
		num("other pieces still go to the nearest column", 2, HudLayout.column("cooldowns", 459, 2, 640));
		num("armorslots: off the bottom row it does too", 2, HudLayout.column("armorslots", 459, 1, 640));
		// Resized in Edit HUD as far as it goes (the editor caps the scale at 2.5 and at roomX / width), a piece that
		// grows right keeps its left edge; capped from its middle, the strip slid left over the hotbar
		for (int sw : new int[]{427, 455, 480, 640, 960}) {
			for (String id : new String[]{"armorslots", "cooldowns"}) {
				double dx = HudLayout.spot(id)[1], w = id.equals("armorslots") ? 82 : 48, x = HudLayout.left(id, 7, dx, sw, w);
				double scale = Math.min(2.5, HudLayout.roomX(id, 7, HudLayout.pivotX(id, 7, x, w), sw) / w);
				if (Math.abs(HudLayout.left(id, 7, dx, sw, w * scale) - x) > 1e-9) {
					fail(id + " at its biggest (" + scale + "x) on a " + sw + " wide screen starts at "
							+ HudLayout.left(id, 7, dx, sw, w * scale) + ", not " + x);
				}
			}
		}
		// every other piece resizes as before: from its anchored edge, or from its middle both ways
		num("resize pivot, left", 10, HudLayout.pivotX("fps", 0, 10, 40));
		num("resize pivot, centre", 30, HudLayout.pivotX("clock", 1, 10, 40));
		num("resize pivot, right", 50, HudLayout.pivotX("ping", 8, 10, 40));
		num("resize pivot, strip off the centre column", 92, HudLayout.pivotX("armorslots", 5, 10, 82));
		num("resize room, left", 470, HudLayout.roomX("fps", 0, 10, 480));
		num("resize room, centre", 400, HudLayout.roomX("clock", 1, 200, 480));
		num("resize room, right", 300, HudLayout.roomX("ping", 8, 300, 480));
		eq("cooldowns: the old right-of-hotbar default moves", cdNew, HudLayout.resolve("cooldowns", new double[]{7, 119, -4, 1.0, 0}, cd));
	}

	// ---- ToastBand: the potions step below toasts (JG-9) -------------------------------------------------

	static final class WithBits {
		final java.util.BitSet occupiedSlots = new java.util.BitSet(5);   // 1.17+
		final java.util.List<Object> visible = new ArrayList<Object>();
	}

	static final class WithArray {
		static final Object[] UNUSED = new Object[3];
		final Object[] visible = new Object[5];                            // 1.16.5
	}

	static final class Neither {
		final java.util.List<Object> visible = new ArrayList<Object>();
	}

	static void num(String what, double want, double got) {
		if (want != got) {
			fail(what + ": want " + want + ", got " + got);
		}
	}

	static void toastBand() {
		Plan potions = PLAN.get("potionhud");
		double[] r = rect(potions, 455, 256, null);   // the default spot at 1366x768
		double x = r[0], y = r[1], w = r[2] - r[0];
		num("no toasts: potions stay", y, ToastBand.below(x, y, w, 455, 0));
		num("one toast (the slot HudLayout keeps free): potions stay", y, ToastBand.below(x, y, w, 455, 1));
		num("two toasts: potions step below them", 2 * 32 + 4, ToastBand.below(x, y, w, 455, 2));
		num("five toasts", 5 * 32 + 4, ToastBand.below(x, y, w, 455, 5));
		num("a box left of the toast column stays", 30, ToastBand.below(4, 30, 60, 455, 3));
		num("a box already below the toasts stays", 150, ToastBand.below(x, 150, w, 455, 3));

		WithBits bits = new WithBits();
		num("BitSet manager, nothing showing", 0, ToastBand.slots(bits));
		bits.occupiedSlots.set(0);
		bits.occupiedSlots.set(2);
		num("BitSet manager: highest taken slot + 1", 3, ToastBand.slots(bits));
		WithArray arr = new WithArray();
		arr.visible[1] = "toast";
		num("array manager: highest filled slot + 1", 2, ToastBand.slots(arr));
		num("unknown manager reads 0", 0, ToastBand.slots(new Neither()));
		num("no manager reads 0", 0, ToastBand.slots(null));
	}

	public static void main(String[] args) {
		// every element id a live module registers has a spot and a planned size
		for (String id : args) {
			if (!HudLayout.has(id)) {
				fail("no HudLayout spot for '" + id + "'");
			}
			if (!PLAN.containsKey(id)) {
				fail("no planned size for '" + id + "' in HudLayoutTests.PLAN");
			}
		}
		for (String id : PLAN.keySet()) {
			if (!HudLayout.has(id)) {
				fail("planned piece '" + id + "' has no HudLayout spot");
			}
		}
		layout(455, 256, true);    // 1366x768, auto GUI scale (3)
		layout(480, 270, true);    // 1920x1080, auto GUI scale (4)
		layout(640, 360, false);   // 1920x1080 at GUI 3
		layout(683, 384, false);   // 1366x768 at GUI 2
		layout(960, 540, false);   // 1920x1080 at GUI 2
		resolveCases();
		toastBand();
		System.out.println(failures == 0 ? "HudLayoutTests: OK (" + PLAN.size() + " pieces, 5 screen sizes)"
				: "HudLayoutTests: " + failures + " failure(s)");
		System.exit(failures == 0 ? 0 : 1);
	}
}
