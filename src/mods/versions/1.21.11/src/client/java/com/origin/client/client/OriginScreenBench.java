package com.origin.client.client;

import com.origin.client.client.hud.HudElements;
import com.origin.client.client.mods.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Dev-only "how does it feel" timer: how long each Origin screen takes from the open call to its first drawn
 * frame, its worst frame in the first 500 ms, its settled frame, and what the HUD costs per frame. OFF unless
 * {@code ORIGIN_SHOTS} is set and {@code ORIGIN_SHOTS_SET=screens} (dev-shots workflow, set "screens"); off,
 * every hook is one static-final check, like OriginFrameLog.
 *
 * <p>Every screen is opened {@link #PASSES} times from the same base (title / in the world), all screens per
 * pass, so pass 1 = the first open of the session and pass 3 = a repeat open. A sampler thread records where
 * the render thread is during passes 1 and 2 only, so pass 3's numbers are free of it. Frame numbers are WORK
 * time (frame start to buffer swap done), not the gap between frames: the menu frame cap never shows up in them.
 * Render thread only, except the sampler. Java 8 syntax: one text for every module, the era calls are at the end.
 */
public final class OriginScreenBench {
	public static final boolean ENABLED = System.getenv("ORIGIN_SHOTS") != null
			&& "screens".equals(System.getenv("ORIGIN_SHOTS_SET"));
	private static final String P = "[OriginScreenBench] ";
	private static final int PASSES = 3;
	private static final long BASE_MS = 600, SETTLE_FROM_MS = 1000, HOLD_MS = 1900, SCROLL_MS = 900, NEAR_MS = 500;
	private static final long HUD_SKIP_MS = 1200, HUD_MS = 5200;

	private static final class Case {
		final String name;
		final Supplier<Screen> open;
		final Runnable before, after;
		final boolean scroll;

		Case(String name, boolean scroll, Supplier<Screen> open, Runnable before, Runnable after) {
			this.name = name;
			this.scroll = scroll;
			this.open = open;
			this.before = before;
			this.after = after;
		}
	}

	// ---- frame recorder ----
	private static final int CAP = 16384;
	private static final long[] at = ENABLED ? new long[CAP] : null;      // frame start
	private static final long[] end = ENABLED ? new long[CAP] : null;     // buffer swap done
	private static final long[] render = ENABLED ? new long[CAP] : null;
	private static final long[] swap = ENABLED ? new long[CAP] : null;
	private static final long[] hud = ENABLED ? new long[CAP] : null;
	private static final long[] alloc = ENABLED ? new long[CAP] : null;   // bytes the render thread allocated in the frame
	private static final long[] hudAlloc = ENABLED ? new long[CAP] : null;
	private static int n = 0;
	private static boolean recording = false;
	private static long renderAt, swapAt, hudAt, hudBytesAt, allocAt;
	private static volatile boolean inWork = false;

	/** Frame start (the render loop's HEAD). */
	public static void frame() {
		if (!ENABLED) {
			return;
		}
		inWork = true;
		long bytes = bytes();
		if (recording && n > 0 && n <= CAP) {
			alloc[n - 1] = bytes - allocAt;
		}
		allocAt = bytes;
		if (recording && n < CAP) {
			at[n] = System.nanoTime();
			end[n] = render[n] = swap[n] = hud[n] = alloc[n] = hudAlloc[n] = 0;
			n++;
		}
	}

	public static void renderBegin() {
		if (ENABLED) {
			renderAt = System.nanoTime();
		}
	}

	public static void renderEnd() {
		if (ENABLED && recording && n > 0) {
			render[n - 1] += System.nanoTime() - renderAt;
		}
	}

	public static void swapBegin() {
		if (ENABLED) {
			swapAt = System.nanoTime();
		}
	}

	public static void swapEnd() {
		if (!ENABLED) {
			return;
		}
		inWork = false;
		if (recording && n > 0) {
			long now = System.nanoTime();
			swap[n - 1] += now - swapAt;
			end[n - 1] = now;
		}
	}

	public static void hudBegin() {
		if (ENABLED) {
			hudBytesAt = bytes();
			hudAt = System.nanoTime();
		}
	}

	public static void hudEnd() {
		if (ENABLED && recording && n > 0) {
			hud[n - 1] += System.nanoTime() - hudAt;
			hudAlloc[n - 1] += bytes() - hudBytesAt;
		}
	}

	private static final com.sun.management.ThreadMXBean THREADS = ENABLED
			? (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean() : null;
	private static long threadId = -1;

	private static long bytes() {
		if (threadId < 0) {
			threadId = Thread.currentThread().getId();
			renderThread = Thread.currentThread();
		}
		return THREADS.getThreadAllocatedBytes(threadId);
	}

	// ---- stack sampler (passes 1 and 2) ----
	private static volatile Thread renderThread;
	private static volatile boolean sampling = false;
	private static final Map<String, Integer> samples = new LinkedHashMap<String, Integer>();
	private static int sampleCount = 0;
	private static boolean samplerStarted = false;

	private static void sampler() {
		if (samplerStarted) {
			return;
		}
		samplerStarted = true;
		Thread t = new Thread(new Runnable() {
			@Override
			public void run() {
				while (true) {
					try {
						Thread.sleep(3);
						if (!sampling || !inWork || renderThread == null) {
							continue;
						}
						StackTraceElement[] st = renderThread.getStackTrace();
						if (st.length == 0) {
							continue;
						}
						String key = key(st);
						synchronized (samples) {
							Integer c = samples.get(key);
							samples.put(key, c == null ? 1 : c + 1);
							sampleCount++;
						}
					} catch (InterruptedException e) {
						return;
					}
				}
			}
		}, "origin-screen-bench-sampler");
		t.setDaemon(true);
		t.start();
	}

	private static String shortName(StackTraceElement e) {
		String c = e.getClassName();
		return c.substring(c.lastIndexOf('.') + 1) + "." + e.getMethodName() + ":" + e.getLineNumber();
	}

	/** The two innermost Origin frames (their own code or a mixin handler), then the innermost frame of all. */
	private static String key(StackTraceElement[] st) {
		StringBuilder b = new StringBuilder();
		int found = 0;
		for (StackTraceElement e : st) {
			boolean mine = e.getClassName().startsWith("com.origin.") || e.getMethodName().contains("origin$")
					|| e.getMethodName().contains("originclient$");
			if (!mine || e.getClassName().endsWith("OriginFrameLog")) {
				continue;
			}
			if (e.getClassName().contains("OriginScreenBench") || e.getClassName().contains("OriginDev")) {
				break;
			}
			b.append(found == 0 ? "" : " < ").append(shortName(e));
			if (++found == 2) {
				break;
			}
		}
		if (found == 0) {
			b.append("(no Origin frame)");
			for (StackTraceElement e : st) {
				if (e.getClassName().startsWith("net.minecraft.") || e.getClassName().startsWith("com.mojang.")) {
					b.append(" ").append(shortName(e));
					break;
				}
			}
		}
		return b.append(" | leaf ").append(shortName(st[0])).toString();
	}

	private static void sampleStart() {
		synchronized (samples) {
			samples.clear();
			sampleCount = 0;
		}
		sampling = true;
	}

	private static void sampleReport(String tag, int top) {
		sampling = false;
		synchronized (samples) {
			List<Map.Entry<String, Integer>> l = new ArrayList<Map.Entry<String, Integer>>(samples.entrySet());
			l.sort((a, b) -> b.getValue() - a.getValue());
			for (int i = 0; i < l.size() && i < top; i++) {
				if (l.get(i).getValue() >= 2) {
					log("  hot " + tag + " " + l.get(i).getValue() + "/" + sampleCount + " " + l.get(i).getKey());
				}
			}
		}
	}

	// ---- statistics ----
	private static String ms(double nanos) {
		return String.format(java.util.Locale.ROOT, "%.1f", nanos / 1e6);
	}

	private static long pct(long[] sorted, double p) {
		return sorted.length == 0 ? 0 : sorted[(int) Math.min(sorted.length - 1, Math.floor(p * sorted.length))];
	}

	/** Work time (start to swap done) of the frames that started in [from, to) ms after t0, sorted. */
	private static long[] work(long t0, long from, long to) {
		long[] v = new long[n];
		int c = 0;
		for (int i = 0; i < n; i++) {
			double s = (at[i] - t0) / 1e6;
			if (end[i] != 0 && s >= from && s < to) {
				v[c++] = end[i] - at[i];
			}
		}
		v = Arrays.copyOf(v, c);
		Arrays.sort(v);
		return v;
	}

	private static long median(long[] src, long t0, long from, long to) {
		long[] v = new long[n];
		int c = 0;
		for (int i = 0; i < n; i++) {
			double s = (at[i] - t0) / 1e6;
			if (end[i] != 0 && s >= from && s < to) {
				v[c++] = src[i];
			}
		}
		v = Arrays.copyOf(v, c);
		Arrays.sort(v);
		return pct(v, 0.5);
	}

	private static long gcMs() {
		long t = 0;
		for (java.lang.management.GarbageCollectorMXBean b : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
			if (!b.getName().contains("Concurrent")) {
				t += Math.max(0, b.getCollectionTime());
			}
		}
		return t;
	}

	/** Every collection, with what asked for it ("System.gc()", "Metadata GC Threshold", "Allocation Failure"...). */
	private static void logCollections() {
		for (java.lang.management.GarbageCollectorMXBean b : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
			((javax.management.NotificationEmitter) b).addNotificationListener((note, ctx) -> {
				if (!com.sun.management.GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(note.getType())) {
					return;
				}
				com.sun.management.GarbageCollectionNotificationInfo i = com.sun.management.GarbageCollectionNotificationInfo
						.from((javax.management.openmbean.CompositeData) note.getUserData());
				long before = 0, after = 0;
				for (java.lang.management.MemoryUsage u : i.getGcInfo().getMemoryUsageBeforeGc().values()) {
					before += u.getUsed();
				}
				for (java.lang.management.MemoryUsage u : i.getGcInfo().getMemoryUsageAfterGc().values()) {
					after += u.getUsed();
				}
				log("gc " + i.getGcName() + " cause=\"" + i.getGcCause() + "\" ms=" + i.getGcInfo().getDuration()
						+ " usedMB=" + before / 1048576 + "->" + after / 1048576 + " during=" + where);
			}, null, null);
		}
	}

	private static volatile String where = "-";

	// ---- the walk ----
	private static List<Case> cases;
	private static int idx = 0, pass = 1, state = 0;
	private static long stateAt = 0;
	private static long openT0, ctorNs, openNs, gcAt, closeMax;
	private static int openFrame;
	private static boolean scrolling;
	private static boolean titleDone = false;

	private static void screens(Minecraft mc, boolean world) {
		long now = System.nanoTime();
		long inState = (now - stateAt) / 1000000L;
		Case c = cases.get(idx);
		switch (state) {
			case 0:   // go back to the base screen: what closing costs is measured here too
				if (c.before != null) {
					c.before.run();
				}
				n = 1;
				at[0] = System.nanoTime();
				end[0] = render[0] = swap[0] = hud[0] = alloc[0] = hudAlloc[0] = 0;
				recording = true;
				stateAt = at[0];
				show(mc, world ? null : "TITLE".equals(c.name) ? vanillaOptions(mc) : newTitle());
				state = 1;
				break;
			case 1:
				if (inState < BASE_MS) {
					return;
				}
				long[] close = work(stateAt - 50000000L, 0, 100000);
				closeMax = close.length == 0 ? 0 : close[close.length - 1];
				gcAt = gcMs();
				if (pass < PASSES) {
					sampleStart();
				}
				long openBytes = bytes();
				// Drop everything but the frame in progress: this tick runs inside it.
				if (n > 0) {
					at[0] = at[n - 1];
					render[0] = swap[0] = hud[0] = alloc[0] = hudAlloc[0] = end[0] = 0;
					n = 1;
				}
				where = c.name + "#" + pass;
				openT0 = System.nanoTime();
				Screen s = c.open.get();
				ctorNs = System.nanoTime() - openT0;
				show(mc, s);
				openNs = System.nanoTime() - openT0;
				openBytesTotal = bytes() - openBytes;
				openFrame = 0;
				stateAt = openT0;
				scrolling = false;
				state = 2;
				break;
			default:
				if (sampling && inState >= 600) {
					sampleReport(c.name + "#" + pass, 7);
				}
				if (c.scroll && inState >= HOLD_MS) {
					scrolling = true;
					// down for the first half, back up for the second
					scroll(mc, inState < HOLD_MS + SCROLL_MS / 2 ? -1 : 1);
				}
				if (inState < HOLD_MS + (c.scroll ? SCROLL_MS : 0)) {
					return;
				}
				report(c, world);
				if (!world && pass == PASSES && SHOT.contains(c.name)) {
					OriginDevWorld.grab(mc, System.getenv("ORIGIN_SHOTS"), "screens_" + c.name.toLowerCase(java.util.Locale.ROOT) + ".png");
				}
				if (c.after != null) {
					c.after.run();
				}
				state = 0;
				if (++idx >= cases.size()) {
					idx = 0;
					pass++;
				}
		}
	}

	private static long openBytesTotal;
	/** Title-side screens saved as a picture after their last open: the look, before and after a speed change. */
	static final List<String> SHOT = Arrays.asList("TITLE", "PACKHUB", "MODMENU");

	private static void report(Case c, boolean world) {
		recording = false;
		long first = end[openFrame] - openT0;
		// Worst frame after the first one, in the first NEAR_MS, and when it came.
		long worst = 0, worstAt = 0;
		int near = 0;
		StringBuilder firstFrames = new StringBuilder();
		for (int i = openFrame + 1; i < n; i++) {
			double t = (at[i] - openT0) / 1e6;
			if (end[i] == 0 || t > NEAR_MS) {
				break;
			}
			near++;
			long w = end[i] - at[i];
			if (i <= openFrame + 5) {
				firstFrames.append(firstFrames.length() == 0 ? "" : ",").append(ms(w));
			}
			if (w > worst) {
				worst = w;
				worstAt = at[i] - openT0;
			}
		}
		long[] steady = work(openT0, SETTLE_FROM_MS, HOLD_MS);
		log("screen=" + c.name + " world=" + (world ? 1 : 0) + " pass=" + pass
				+ " firstDrawn=" + ms(first) + " ctor=" + ms(ctorNs) + " open=" + ms(openNs)
				+ " firstRender=" + ms(render[openFrame]) + " firstSwap=" + ms(swap[openFrame])
				+ " worst500=" + ms(worst) + "@" + worstAt / 1000000L + " n500=" + near + " next5=" + firstFrames
				+ " steadyP50=" + ms(pct(steady, 0.5)) + " steadyP95=" + ms(pct(steady, 0.95)) + " steadyN=" + steady.length
				+ " steadyRender=" + ms(median(render, openT0, SETTLE_FROM_MS, HOLD_MS))
				+ " steadyKB=" + median(alloc, openT0, SETTLE_FROM_MS, HOLD_MS) / 1024
				+ " openKB=" + openBytesTotal / 1024 + " closeMax=" + ms(closeMax) + " gcMs=" + (gcMs() - gcAt));
		if (c.scroll) {
			long[] sc = work(openT0, HOLD_MS, HOLD_MS + SCROLL_MS);
			log("scroll=" + c.name + " world=" + (world ? 1 : 0) + " pass=" + pass + " p50=" + ms(pct(sc, 0.5)) + " p95=" + ms(pct(sc, 0.95))
					+ " max=" + ms(sc.length == 0 ? 0 : sc[sc.length - 1]) + " n=" + sc.length + " scrolled=" + scrolling
					+ " KB=" + median(alloc, openT0, HOLD_MS, HOLD_MS + SCROLL_MS) / 1024);
		}
	}

	/** Title screens; calls nothing else once it returns true. */
	static boolean titleStep(Minecraft mc) {
		if (titleDone) {
			return true;
		}
		try {
			if (cases == null) {
				sampler();
				logCollections();
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);
				cases = titleCases(mc);
				log("title walk: " + cases.size() + " screens x " + PASSES + " passes");
			}
			if (pass <= PASSES) {
				screens(mc, false);
				if (pass <= PASSES) {
					return false;
				}
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.error(P + "title step threw at " + idx, t);
			if (skipCase()) {
				return false;
			}
		}
		titleDone = true;
		cases = null;
		return true;
	}

	/** One broken screen loses its own numbers, not the run. */
	private static boolean skipCase() {
		if (cases == null) {
			return false;
		}
		recording = false;
		sampling = false;
		state = 0;
		if (++idx >= cases.size()) {
			idx = 0;
			pass++;
		}
		return pass <= PASSES;
	}

	private static int worldPhase = 0, hudWindow = 0;
	private static final String[] HUD_ORDER = {"off", "default", "busy", "busy", "default", "off", "off", "default", "busy"};
	private static final Map<String, Boolean> hudSaved = new LinkedHashMap<String, Boolean>();

	/** In the world (OriginDevWorld.inWorldTick hands over once the HUD is up); true = finished. */
	static boolean worldStep(Minecraft mc) {
		try {
			if (worldPhase == 0) {
				cases = worldCases(mc);
				idx = 0;
				pass = 1;
				state = 0;
				worldPhase = 1;
				lookUp(mc);
				log("world walk: " + cases.size() + " screens x " + PASSES + " passes");
			}
			if (worldPhase == 1) {
				if (pass <= PASSES) {
					screens(mc, true);
				}
				if (pass > PASSES) {
					worldPhase = 2;
					state = 0;
					show(mc, null);
					for (HudElements.Element e : HudElements.ALL) {
						hudSaved.put(e.modId(), Mods.on(e.modId()));
					}
					log("hud default on: " + onList());
				}
				return false;
			}
			return hudStep(mc);
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.error(P + "world step threw (phase " + worldPhase + ", case " + idx + ")", t);
			if (worldPhase == 1) {
				skipCase();
				return false;
			}
			return true;
		}
	}

	private static String onList() {
		StringBuilder b = new StringBuilder();
		for (Map.Entry<String, Boolean> e : hudSaved.entrySet()) {
			if (e.getValue()) {
				b.append(b.length() == 0 ? "" : ",").append(e.getKey());
			}
		}
		return b + " (of " + hudSaved.size() + ")";
	}

	private static boolean hudStep(Minecraft mc) {
		String mode = HUD_ORDER[hudWindow];
		if (state == 0) {
			for (Map.Entry<String, Boolean> e : hudSaved.entrySet()) {
				boolean want = "busy".equals(mode) || "default".equals(mode) && e.getValue();
				if (Mods.on(e.getKey()) != want) {
					Mods.setOn(e.getKey(), want);
				}
			}
			n = 0;
			recording = true;
			stateAt = System.nanoTime();
			if ("busy".equals(mode)) {
				sampleStart();
			}
			state = 1;
			return false;
		}
		if ((System.nanoTime() - stateAt) / 1000000L < HUD_MS) {
			return false;
		}
		recording = false;
		long[] w = work(stateAt, HUD_SKIP_MS, HUD_MS);
		long[] start = work(stateAt, 0, 400);
		log("hud=" + mode + " window=" + hudWindow + " workP50=" + ms(pct(w, 0.5)) + " workP95=" + ms(pct(w, 0.95)) + " n=" + w.length
				+ " hudMs=" + String.format(java.util.Locale.ROOT, "%.3f", median(hud, stateAt, HUD_SKIP_MS, HUD_MS) / 1e6)
				+ " hudBytes=" + median(hudAlloc, stateAt, HUD_SKIP_MS, HUD_MS)
				+ " frameKB=" + median(alloc, stateAt, HUD_SKIP_MS, HUD_MS) / 1024
				+ " switchMax=" + ms(start.length == 0 ? 0 : start[start.length - 1]));
		if ("busy".equals(mode)) {
			sampleReport("HUD-busy" + hudWindow, 14);
		}
		state = 0;
		return ++hudWindow >= HUD_ORDER.length;
	}

	private static void log(String s) {
		com.origin.client.OriginClient.LOGGER.info(P + s);
	}

	private static void blur(boolean on) {
		Mods.setOn("menublur", on);
		Mods.set("menublur", "inventory", on);
	}

	private static Case of(String name, boolean scroll, Supplier<Screen> open) {
		return new Case(name, scroll, open, null, null);
	}

	private OriginScreenBench() {
	}

	// ---- the screens, opened the way the game opens them ----

	private static List<Case> shared() {
		List<Case> l = new ArrayList<Case>();
		// Control: a plain Minecraft screen (what "nothing of ours" costs on this runner).
		l.add(of("VANILLA_OPTIONS", false, () -> vanillaOptions(Minecraft.getInstance())));
		l.add(of("MODMENU", true, () -> new com.origin.client.client.gui.OriginModMenuScreen()));
		l.add(of("MODPAGE", true, () -> new com.origin.client.client.gui.OriginModMenuScreen(null, "keystrokes")));
		l.add(of("EDITHUD", false, () -> new com.origin.client.client.hud.HudEditorScreen(true)));
		l.add(of("COSMETICS", false, () -> new com.origin.client.client.gui.CosmeticsScreen(null)));
		l.add(of("WAYPOINTS", false, () -> new com.origin.client.client.waypoints.WaypointScreen()));
		l.add(new Case("FRIENDS", false, () -> new com.origin.client.client.gui.FriendsScreen(null),
				() -> com.origin.client.client.social.SocialDemo.installHome(),
				() -> com.origin.client.client.social.SocialDemo.clear()));
		return l;
	}

	private static List<Case> titleCases(Minecraft mc) {
		List<Case> l = shared();
		l.add(0, of("TITLE", false, () -> newTitle()));
		l.add(of("PACKHUB", true, () -> new com.origin.client.client.packs.ResourcePackHubScreen(null)));
		l.add(of("SHADERS", true, () -> new com.origin.client.client.shaders.ShaderBrowserScreen(null)));
		return l;
	}

	private static List<Case> worldCases(Minecraft mc) {
		List<Case> l = shared();
		l.add(of("PAUSE", false, () -> newPause()));
		l.add(new Case("INVENTORY", false, () -> newInventory(mc), () -> blur(false), null));
		l.add(new Case("INVENTORY_BLUR", false, () -> newInventory(mc), () -> blur(true), () -> blur(false)));
		return l;
	}

	// ---- era calls ----
	private static void show(Minecraft mc, Screen s) {
		mc.setScreen(s);
	}

	private static Screen newTitle() {
		return new net.minecraft.client.gui.screens.TitleScreen();
	}

	private static Screen vanillaOptions(Minecraft mc) {
		return new net.minecraft.client.gui.screens.options.OptionsScreen(new net.minecraft.client.gui.screens.TitleScreen(), mc.options);
	}

	private static Screen newPause() {
		return new net.minecraft.client.gui.screens.PauseScreen(true);
	}

	private static Screen newInventory(Minecraft mc) {
		return new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player);
	}

	private static void lookUp(Minecraft mc) {
		mc.player.setXRot(-90f);
	}

	private static void scroll(Minecraft mc, int dir) {
		Screen s = mc.screen;
		if (s != null) {
			s.mouseScrolled(mc.getWindow().getGuiScaledWidth() * 0.55, mc.getWindow().getGuiScaledHeight() * 0.55, 0, dir);
		}
	}
}
