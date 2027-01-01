package com.origin.client.client;

import com.origin.client.client.hooks.OriginHooks;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.util.KeyCodes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.MathHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

// Client entrypoint + per-tick feature hub. All feature state lives in the
// Mods registry (originclient-mods.json); the legacy FEATURES object stays
// only as the migration source and for its transient sprint/sneak state.
//
// 1.8.9: OriginClient (the @Mod) calls init(); the hub registers itself on the
// Forge buses through OriginHooks (TickEvent.ClientTickEvent END = 1.16.5's
// END_CLIENT_TICK), then every area's hooks class. Unlike 1.16.5's hub it does
// NOT init or tick other areas' features -- each area does that from its own
// hooks/<Area>Hooks so the areas land and fail independently. What stays here
// is the hub's own list: zoom/freelook latches, toggle sprint/sneak, chat
// background/scale, hitboxes switch, Full Bright / scoreboard / nametag / chunk
// border keys, time changer input, fly boost, weather thunder sounds, the
// waypoint keybinds + death-waypoint edge, the Tab key sticky + sync, General
// settings, and the on-exit flush.
public class OriginClientMod {
	public static final OriginFeatures FEATURES = OriginConfig.load();

	private static OriginClientMod instance;

	private boolean freelookWasDown = false;
	// Alt+Tab guard for Freelook's default Left Alt (ticks since the last key press, capped)
	// and the deferred "Freelook is off on Hypixel" line. 10 ticks = half a second.
	private static final int ALT_TAB_TICKS = 10, FREELOOK_SAY_DELAY_TICKS = 3;
	private int freelookTicksSincePress = ALT_TAB_TICKS + 1;
	private int freelookFocusTicks = ALT_TAB_TICKS + 1;
	private boolean freelookSayPending = false, freelookIgnoreHold = false;
	private int savedPerspective = -1;
	// static: GameSettingsZoomMixin reads them around every options.txt write (chatOptionsForSave)
	private static boolean chatApplied = false;
	private static float savedChatScale = 1.0f;
	// What Origin last put into vanilla's chatScale (-1 = nothing): a vanilla value that
	// differs was moved by the player in Chat Settings (MEDIA-2).
	private static float appliedChatScale = -1f;
	private boolean hitboxesApplied = false;
	private boolean chunkKeyWasDown = false;
	private boolean sprintKeyWasDown = false, sneakKeyWasDown = false;
	private boolean scoreboardKeyWasDown = false;
	private boolean fullbrightKeyWasDown = false;
	private boolean zoomKeyWasDown = false;
	private boolean timeIncWasDown = false, timeDecWasDown = false;
	// static so previewTimeSlider (called from the mod menu) can fold it in too.
	private static double timePassageAccum = 0;
	// The sky's time at the last client tick and how far Time Passage moves it per tick, so
	// timePassageFrame can fill in the frames between two ticks.
	private static double timeAtTick = 6000, timeStep = 0;

	// Live time-changer output, read by the world area's time hook every frame.
	public static volatile double timeOverride = 6000;
	// Toggle-mode zoom latch. zoomActive = zoom is engaged this tick (the target
	// the world area's FOV hook eases toward, frame-side). zoomScrollFactor is a
	// transient scroll-to-zoom multiplier, reset whenever zoom disengages.
	public static volatile boolean zoomToggled = false;
	public static volatile boolean zoomActive = false;
	public static volatile double zoomScrollFactor = 1.0;
	// Nametag toggle latches, read by the world area's nametag hook.
	public static volatile boolean nametagsHidden = false, playerNametagsHidden = false;
	// Whether the Tab Editor's custom player-list overlay should draw this frame. Set
	// each tick; read by the HUD area. Origin drives its own visibility (not
	// vanilla's, which refuses to show the list on a solo local server) so it also
	// previews in single-player and never double-draws with vanilla.
	public static volatile boolean tabListVisible = false;
	private boolean nametagAllKeyWasDown = false, nametagPlayerKeyWasDown = false;

	// Tab Editor: sticky tap-vs-hold state + two-way keybind sync bookkeeping.
	private boolean tabKeyWasDown = false;
	private boolean tabStickyOn = false;
	private long tabPressAt = 0;
	private boolean tabSyncInit = false;
	private int lastOurTabKey = -1, lastMcTabKey = -1;
	// Zoom / Freelook: the mod-menu key and its Controls entry are ONE key (syncedKeyDown).
	private final KeyLink zoomLink = new KeyLink(), freelookLink = new KeyLink();
	// Zoomed Sensitivity + Smooth Camera (zoom/freelook) save-and-restore state.
	private static boolean zoomSensApplied = false;
	private static float savedSensitivity = 0.5f;
	private static float zoomedSensitivity = 0.5f;
	private static boolean smoothCamApplied = false;
	private static boolean savedSmoothCam = false;
	// Fly Boost restore latch + thunder-sound cadence counter.
	private boolean flyBoostApplied = false;
	// Fly Boost's own numbers: the speed in effect before boosting (what comes back when the
	// boost ends) and the boosted speed it last set (a different reading = someone else,
	// e.g. a server plugin, changed the speed meanwhile, and that becomes the new base).
	private float flyBoostBase, flyBoostSet;
	private int thunderSoundTicks = 0;
	// Edge-trigger for death waypoints: true while the player is alive, so a death
	// drops exactly one waypoint on the alive->dead transition.
	private boolean wasAlive = false;
	// Latched fail-soft: a hub section that throws is switched off for the session.
	private boolean tickBroken = false;

	/** Called once by OriginClient (FMLInitializationEvent). */
	public static void init() {
		// Which of Origin's mods step aside for the player's own (a perspective mod ->
		// Freelook, Epic Zoomer -> Zoom). First, before anything reads Mods.on.
		com.origin.client.client.mods.StepAsideDetect.run();
		if (OriginBench.probeOnly()) {
			// CI "OptiFine-only" baseline (ORIGIN_BENCH_PROBE=1, benchmark mode only, never a player's
			// game): Origin stays inert -- no hooks, keys, HUD or flush thread -- and only the
			// benchmark runs, so its frame times are the stack without Origin's own work.
			OriginBench.install();
			return;
		}
		OriginDevShots.applyStyleOverride();   // dev-only (env ORIGIN_SHOTS_STYLE); no-op for players
		// Music starts off on 1.8.9, once per game folder (before the title music can start).
		com.origin.client.client.mods.MusicDefault.applyOnce(Minecraft.getMinecraft());
		OriginKeyBindings.register();
		instance = new OriginClientMod();
		OriginHooks.registerObject(instance);
		// Every area's hooks class (Menu, ModMenu, Hud, World, Social, Server).
		OriginHooks.registerAll();
		// Benchmark mode (-Dorigin.bench=..., tools/bench/bench-189.ps1): off for players.
		OriginBench.install();
		// Resource Pack Hub: finish uninstalls that had to wait for Minecraft to
		// release a pack (now, and after every resource reload). Its "Browse Packs"
		// button on the Resource Packs screen is added by MenuHooks.
		try {
			com.origin.client.client.packs.PackHub.register();
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin pack hub: init failed", t);
		}
		// 1.8.9: Forge 1.8.9 has no client-stopping event. Minecraft.shutdown()
		// ends in System.exit, which runs JVM shutdown hooks: the single
		// authoritative autosave happens there (mod settings + HUD positions,
		// legacy flags, vanilla options). Every store already saves eagerly.
		try {
			Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
				@Override
				public void run() {
					onClientStopping(Minecraft.getMinecraft());
				}
			}, "Origin config flush"));
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: no exit flush hook (settings still save on change)", t);
		}
	}

	/** Called once by OriginClient (FMLPostInitializationEvent): main thread, loading screen still up. */
	public static void postInit() {
		if (!OriginBench.probeOnly()) {
			com.origin.client.client.render.MenuArt.upload();
		}
	}

	// ---- the hub tick ----

	@SubscribeEvent
	public void onClientTick(TickEvent.ClientTickEvent event) {
		if (event.phase != TickEvent.Phase.END || tickBroken) {
			return;
		}
		try {
			onEndTick(Minecraft.getMinecraft());
		} catch (Throwable t) {
			// Mandate 4: a hub bug turns the hub off, never the game.
			tickBroken = true;
			com.origin.client.OriginClient.LOGGER.error("Origin tick hub failed; its features are off for this session", t);
			// The hub never ticks again, so nothing would ever put back Zoom's
			// sensitivity, Freelook's perspective or the smooth camera: hand
			// them back now so the player isn't stuck zoomed or in third person.
			try {
				Minecraft mc = Minecraft.getMinecraft();
				releaseCameraMods(mc);
				if (savedPerspective >= 0) {
					mc.gameSettings.thirdPersonView = savedPerspective;
					savedPerspective = -1;
				}
			} catch (Throwable ignored) {
				// already failing soft
			}
		}
		// Vanilla options save the moment they change (Settings Sync needs it);
		// Zoom's sensitivity / smooth camera / perspective are not the player's
		// settings, so options.txt waits until they are put back.
		OptionsAutosave.held = zoomSensApplied || smoothCamApplied || savedPerspective >= 0;
		OptionsAutosave.tick(Minecraft.getMinecraft());
		tickWindowTitle(Minecraft.getMinecraft());
	}

	// The window title last set by tickWindowTitle (null = not yet).
	private static String windowTitle;

	/**
	 * The game window's title names Origin and the signed-in player (G121-12, util/WindowTitles),
	 * as on the Fabric versions: "Origin 1.8.9 - Steve - Singleplayer". 1.8.9 has no
	 * createTitle()/updateTitle(): createDisplay sets "Minecraft 1.8.9" once and nothing updates
	 * it, so the title is rebuilt here each tick (the same where-labels 1.21.1's createTitle
	 * uses) and handed to LWJGL2's Display only when it changed. Fail-soft: the title stays.
	 */
	private static void tickWindowTitle(Minecraft mc) {
		try {
			String where = "";
			if (mc.theWorld != null) {
				net.minecraft.server.integrated.IntegratedServer local = mc.getIntegratedServer();
				if (local != null) {
					where = local.getPublic() ? " - Multiplayer (LAN)" : " - Singleplayer";
				} else {
					where = " - Multiplayer (3rd-party Server)";
				}
			}
			String title = com.origin.client.client.util.WindowTitles.origin(
					"Minecraft 1.8.9" + where, mc.getSession() == null ? null : mc.getSession().getUsername());
			if (!title.equals(windowTitle)) {
				windowTitle = title;
				org.lwjgl.opengl.Display.setTitle(title);
				com.origin.client.OriginClient.LOGGER.info("Origin: window title \"{}\"", title);
			}
		} catch (Throwable ignored) {
			// the window keeps its title
		}
	}

	// Flush everything to disk once, when Minecraft is shutting down. Each
	// store is saved in its own try so a failure in one never blocks the
	// others, and nothing here is allowed to throw into the shutdown path.
	private static void onClientStopping(Minecraft client) {
		try {
			// a slider mid-drag or a half-typed text field in the mod menu
			if (client != null && client.currentScreen instanceof com.origin.client.client.gui.OriginModMenuScreen) {
				((com.origin.client.client.gui.OriginModMenuScreen) client.currentScreen).commitPendingEdits();
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: failed to keep the mod menu's last edit on exit", t);
		}
		try {
			// a "Try it" still running (or unanswered) must not stay applied after quitting
			com.origin.client.client.mods.FpsCoach.restoreHeld();
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: failed to put back an FPS Coach try on exit", t);
		}
		try {
			Mods.flush();                     // mod settings + HUD positions -> originclient-mods.json
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: failed to save mod settings on exit", t);
		}
		try {
			OriginConfig.save(FEATURES);      // legacy feature flags -> originclient.json
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: failed to save feature flags on exit", t);
		}
		try {
			if (client != null && client.gameSettings != null) {
				// put back any value the hub swapped in for the moment, then save
				OriginClientMod hub = instance;
				if (hub != null) {
					hub.restoreTransientOptions(client);
				}
				client.gameSettings.saveOptions();   // vanilla game options -> options.txt
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: failed to save game options on exit", t);
		}
	}

	// Zoom sensitivity / smooth camera / perspective are swapped in only while a
	// key is held; never let a quit mid-zoom write the temporary value to disk.
	private void restoreTransientOptions(Minecraft client) {
		if (zoomSensApplied) {
			client.gameSettings.mouseSensitivity = savedSensitivity;
		}
		if (smoothCamApplied) {
			client.gameSettings.smoothCamera = savedSmoothCam;
		}
		if (savedPerspective >= 0) {
			client.gameSettings.thirdPersonView = savedPerspective;
		}
		if (chatApplied) {
			client.gameSettings.chatScale = savedChatScale;
		}
	}

	/**
	 * Feeds util/KeyTaps (G121-7): every key PRESS (it counts those made with no screen open),
	 * so Origin's toggle keys catch a tap shorter than a client tick, and F3 combos are known. 1.8.9: runTick drains LWJGL2's
	 * Keyboard queue inside the tick and FML fires KeyInputEvent once per event, so a key
	 * that went down and up within one tick is "up" again by the END-phase read; this sees
	 * the down event itself. Observes only. Codes are LWJGL2 (what Mods.keyCode returns).
	 */
	@SubscribeEvent
	public void onKeyInput(net.minecraftforge.fml.common.gameevent.InputEvent.KeyInputEvent event) {
		try {
			if (org.lwjgl.input.Keyboard.getEventKeyState() && !org.lwjgl.input.Keyboard.isRepeatEvent()) {
				int key = org.lwjgl.input.Keyboard.getEventKey();
				// Same test vanilla's own F3 combos use in this loop (BMOD-1): a key pressed
				// with F3 held belongs to F3+B / F3+G ..., never to an Origin feature.
				boolean f3Held = key != org.lwjgl.input.Keyboard.KEY_F3
						&& org.lwjgl.input.Keyboard.isKeyDown(org.lwjgl.input.Keyboard.KEY_F3);
				com.origin.client.client.util.KeyTaps.onKey(key, 1, f3Held,
						Minecraft.getMinecraft().currentScreen != null);
			}
		} catch (Throwable ignored) {
			// the tick's own key read still works
		}
	}

	/**
	 * Mouse-button presses into util/KeyTaps (INPUT-4), like onKeyInput for keys: an Origin key
	 * bound to Mouse 4 / 5 is read raw at the tick's end, after runTick has drained LWJGL2's
	 * Mouse queue, so a quick click was already "up". Codes are LWJGL2's buttons (0 left,
	 * 1 right, 2 middle, 3.. side), the same numbering as Origin's -100 + button codes.
	 */
	@SubscribeEvent
	public void onMouseInput(net.minecraftforge.fml.common.gameevent.InputEvent.MouseInputEvent event) {
		try {
			int button = org.lwjgl.input.Mouse.getEventButton();
			if (button >= 0 && org.lwjgl.input.Mouse.getEventButtonState()) {
				com.origin.client.client.util.KeyTaps.onMouse(button, 1,
						Minecraft.getMinecraft().currentScreen != null);
			}
		} catch (Throwable ignored) {
			// the tick's own button read still works
		}
	}

	/**
	 * A press of an Origin toggle key since the last tick, outside screens (util/KeyTaps,
	 * G121-7): a tap that went down and up between two ticks is never "down" when the tick
	 * reads the key, so the toggles also ask this. Call it every tick, first in the
	 * condition, so a press is spent on that tick (two reads of one press = one toggle).
	 */
	private static boolean tapped(Minecraft client, int lwjglKey) {
		return com.origin.client.client.util.KeyTaps.consume(lwjglKey) && client.currentScreen == null;
	}

	/** The Open Mod Menu key from Controls (Right Shift by default) as a keyboard key code, or 0 when it is
	 *  unbound or a mouse button. The Origin menu and Edit HUD close on the same key that opens them: they
	 *  used to close on Right Shift only, so a player who moved the menu to another key couldn't close it
	 *  with that key, and Right Shift still closed it. */
	public static int modMenuKey() {
		try {
			int code = OriginKeyBindings.openModMenu.getKeyCode();   // LWJGL 2 key; mouse binds are negative
			return code > 0 ? code : 0;
		} catch (Throwable t) {
			return org.lwjgl.input.Keyboard.KEY_RSHIFT;   // fail soft: the default key
		}
	}

	/** True when keyCode (this version's key code, as the screen got it) is the Open Mod Menu key. */
	public static boolean isModMenuKey(int keyCode) {
		int k = modMenuKey();
		return k > 0 && keyCode == k;
	}

	/** True while the Open Mod Menu key is held (keyboard only, see modMenuKey). */
	public static boolean modMenuKeyDown() {
		int k = modMenuKey();
		return k > 0 && isRawKeyDown(k);
	}

	/** Down now, or pressed and already let go since the last read (util/KeyTaps: a tap shorter than a
	 *  tick, keyboard or mouse). For Origin's edge-triggered keys ("down now, up last tick"), so a quick
	 *  tap is never missed (INPUT-4). Spends the tap: one read per key per tick. Keys that act while
	 *  held keep isRawKeyDown, where a tap must not count as a one-tick hold. */
	public static boolean keyDownOrTapped(int code) {
		boolean tap = com.origin.client.client.util.KeyTaps.consume(code);
		return isRawKeyDown(code) || tap;
	}

	/** Raw key state for the mod-menu's rebindable keys. 1.8.9: an LWJGL2 code
	 *  (what Mods.keyCode returns; mouse = -100 + button; -1 / 0 = unbound). */
	public static boolean isRawKeyDown(int lwjglKey) {
		return KeyCodes.isDown(lwjglKey);
	}

	/**
	 * True while Toggle Sprint is engaged -- mixin/core/KeyBindingMixin then
	 * reports the vanilla sprint key as held, so the GAME starts the sprint
	 * itself, at the exact point in the tick it normally would.
	 *
	 * That is what gives the toggle its memory. A screen, a pause, a server hop
	 * or a wall bump ends the sprint exactly the way vanilla always did, and
	 * vanilla re-starts it on the first tick the player is moving again -- so it
	 * never needs re-toggling; only an un-toggle turns it off. Every vanilla
	 * rule stays in force too: no sprinting inside a screen, at low hunger, or
	 * while eating/blocking.
	 */
	public static boolean sprintKeyHeldByToggle(KeyBinding key) {
		if (!FEATURES.sprintToggledOn) {
			return false;
		}
		Minecraft mc = Minecraft.getMinecraft();
		if (mc == null || mc.gameSettings == null || key != mc.gameSettings.keyBindSprint) {
			return false;
		}
		if (mc.currentScreen != null) {
			return false;   // vanilla releases every key in a screen; don't lie to it
		}
		return Mods.on("togglesprint") && Mods.bool("togglesprint", "sprint");
	}

	/**
	 * 1.8.9: toggle sneak the same way. 1.16.5 set the player's shift state
	 * directly; on 1.8.9 MovementInputFromOptions re-reads the sneak KEY every
	 * tick, so the toggle makes that key read as held (KeyBindingMixin) and the
	 * game sneaks by its own rules. Releasing the toggle simply stops lying.
	 */
	public static boolean sneakKeyHeldByToggle(KeyBinding key) {
		if (!FEATURES.sneakToggledOn) {
			return false;
		}
		Minecraft mc = Minecraft.getMinecraft();
		if (mc == null || mc.gameSettings == null || key != mc.gameSettings.keyBindSneak) {
			return false;
		}
		if (mc.currentScreen != null) {
			return false;
		}
		return Mods.on("togglesprint") && Mods.bool("togglesprint", "sneak");
	}

	/** The one question KeyBindingMixin asks. */
	public static boolean keyHeldByToggle(KeyBinding key) {
		try {
			return sprintKeyHeldByToggle(key) || sneakKeyHeldByToggle(key);
		} catch (Throwable t) {
			return false;
		}
	}

	/**
	 * 1.8.9: the chat line background colour (GuiNewChat.drawChat's per-line
	 * drawRect, hooked by mixin/core/GuiNewChatMixin). 1.8.9 ties that box to the
	 * text alpha (vanilla: half the line's text alpha) and has no separate
	 * "text background opacity" option (1.14+), so the Chat mod's Background
	 * Opacity is applied here: the line's text alpha x the slider. The default
	 * 0.5 reproduces vanilla exactly. Mod off -> vanilla's colour untouched.
	 */
	public static int chatBackground(int vanillaColor) {
		try {
			if (!Mods.on("chat")) {
				return vanillaColor;
			}
			int textAlpha = Math.min(255, ((vanillaColor >>> 24) & 0xFF) * 2);
			double op = Math.max(0.0, Math.min(1.0, Mods.num("chat", "opacity")));
			int a = (int) Math.round(textAlpha * op);
			return (a << 24) | (vanillaColor & 0xFFFFFF);
		} catch (Throwable t) {
			return vanillaColor;
		}
	}

	/** Dev-only boot-smoke marker (env ORIGIN_SMOKE, set by tools/boot-smoke/smoke.py): pending until the title screen is first up. */
	private static boolean smokeTitlePending = System.getenv("ORIGIN_SMOKE") != null;
	/** Dev-only in-world smoke step (env ORIGIN_SMOKE_WORLD = shots dir, smoke.py --inworld): after the title marker,
	 *  OriginDevWorld.inWorldTick enters a flat world, shoots the HUD and the Mod Menu, and Saves and Quits. */
	private static final String SMOKE_WORLD_DIR = System.getenv("ORIGIN_SMOKE") != null ? System.getenv("ORIGIN_SMOKE_WORLD") : null;

	private void onEndTick(Minecraft client) {
		// boot-smoke's "ready" = the title screen really reached (not just GL up). Players never set ORIGIN_SMOKE.
		if (smokeTitlePending && OriginDevShots.isTitle(client.currentScreen)) {
			smokeTitlePending = false;
			com.origin.client.OriginClient.LOGGER.info("[origin-smoke] title screen reached");
		}
		// Dev-only screenshot matrix (env ORIGIN_SHOTS) — see OriginDevShots.
		if (OriginDevShots.enabled()) {
			OriginDevShots.tick(client);
		} else if (SMOKE_WORLD_DIR != null && !smokeTitlePending) {
			OriginDevWorld.inWorldTick(client, SMOKE_WORLD_DIR, () -> {
			});
		}
		// 1.8.9: Right Shift (OriginKeyBindings.openModMenu) is consumed by the
		// modmenu area's ModMenuHooks, which opens the HUD editor screen.

		// Copy Coordinates: press the (unbound-by-default) key to drop your XYZ on
		// the clipboard -- any time you're in a world, Coordinates HUD on or off
		// (same as 1.21.1; the card's old "Copy Coords To Clipboard" switch is gone,
		// an old config's copyClipboard value is simply no longer read).
		while (OriginKeyBindings.copyCoords.isPressed()) {
			EntityPlayerSP p = client.thePlayer;
			if (p != null) {
				String c = MathHelper.floor_double(p.posX) + ", " + MathHelper.floor_double(p.posY) + ", "
						+ MathHelper.floor_double(p.posZ);
				GuiScreen.setClipboardString(c);
				actionBar(client, "Copied coordinates: " + c);
			}
		}

		// Waypoints — three activation paths (in addition to the mod-card ENABLED
		// toggle and the in-menu toggle in WaypointScreen).
		while (OriginKeyBindings.waypointToggle.isPressed()) {
			Mods.setOn("waypoints", !Mods.on("waypoints"));
		}
		while (OriginKeyBindings.waypointMenu.isPressed()) {
			if (client.currentScreen == null) {
				client.displayGuiScreen(new com.origin.client.client.waypoints.WaypointScreen());
			}
		}
		while (OriginKeyBindings.waypointCreate.isPressed()) {
			// Opens the Waypoints screen straight into a fresh Create form.
			if (client.currentScreen == null) {
				client.displayGuiScreen(new com.origin.client.client.waypoints.WaypointScreen(true));
			}
		}
		// Death waypoint: drop one on the alive->dead transition (edge-triggered).
		EntityPlayerSP wp = client.thePlayer;
		boolean dead = wp != null && (wp.isDead || wp.getHealth() <= 0f);
		if (dead && wasAlive && Mods.on("waypoints") && Mods.bool("waypoints", "deathWaypoints")) {
			com.origin.client.client.waypoints.Waypoints.onDeath(MathHelper.floor_double(wp.posX),
					MathHelper.floor_double(wp.posY), MathHelper.floor_double(wp.posZ),
					com.origin.client.client.waypoints.Waypoints.currentDim());
		}
		wasAlive = wp != null && !dead;

		applyChat(client);
		applyHitboxes(client);
		applyWeather(client);
		applyTimeChanger(client);
		GeneralSettings.tick(client);

		EntityPlayerSP player = client.thePlayer;
		if (player == null) {
			releaseCameraMods(client);   // left the world: Zoom / Freelook end, settings come back
			return;
		}

		// Scoreboard hide toggle keybind (+ optional action-bar message)
		boolean sbDown = client.currentScreen == null && isRawKeyDown(Mods.keyCode("scoreboard", "toggleKey"));
		if (tapped(client, Mods.keyCode("scoreboard", "toggleKey")) || (sbDown && !scoreboardKeyWasDown)) {
			// The hide is only honoured with the Scoreboard mod on: with it off the key used to say
			// "Scoreboard hidden" and change nothing. Now it switches the mod on and hides (like Full Bright).
			boolean hidden = !Mods.on("scoreboard") || !Mods.bool("scoreboard", "hideScoreboard");
			if (hidden && !Mods.on("scoreboard")) {
				Mods.setOn("scoreboard", true);
			}
			Mods.set("scoreboard", "hideScoreboard", hidden);
			if (Mods.bool("scoreboard", "displayToggleMessage")) {
				actionBar(client, hidden ? "Scoreboard hidden" : "Scoreboard shown");
			}
		}
		scoreboardKeyWasDown = sbDown;

		// Full Bright toggle keybind flips the mod's own sub-toggle
		boolean fbDown = client.currentScreen == null && isRawKeyDown(Mods.keyCode("fullbright", "key"));
		if (tapped(client, Mods.keyCode("fullbright", "key")) || (fbDown && !fullbrightKeyWasDown)) {
			// With the Lighting mod off the key used to flip a hidden setting and nothing
			// changed on screen: now it switches Lighting on with Full Bright.
			boolean on = !Mods.on("fullbright") || !Mods.bool("fullbright", "fullBright");
			if (on && !Mods.on("fullbright")) {
				Mods.setOn("fullbright", true);
			}
			Mods.set("fullbright", "fullBright", on);
			actionBar(client, on ? "Full Bright on" : "Full Bright off");
		}
		fullbrightKeyWasDown = fbDown;

		// Nametag toggle keybinds (default unbound). Toggle All hides every
		// nametag; Toggle Players hides only other players'.
		boolean naDown = client.currentScreen == null && isRawKeyDown(Mods.keyCode("nametags", "toggleAll"));
		if (tapped(client, Mods.keyCode("nametags", "toggleAll")) || (naDown && !nametagAllKeyWasDown)) {
			// only honoured with the Nametags mod on: with it off, switch it on and hide (like Full Bright)
			nametagsHidden = !Mods.on("nametags") || !nametagsHidden;
			if (nametagsHidden && !Mods.on("nametags")) {
				Mods.setOn("nametags", true);
			}
			if (Mods.bool("nametags", "displayToggleMessage")) {
				actionBar(client, nametagsHidden ? "Nametags hidden" : "Nametags shown");
			}
		}
		nametagAllKeyWasDown = naDown;

		boolean npDown = client.currentScreen == null && isRawKeyDown(Mods.keyCode("nametags", "togglePlayers"));
		if (tapped(client, Mods.keyCode("nametags", "togglePlayers")) || (npDown && !nametagPlayerKeyWasDown)) {
			playerNametagsHidden = !Mods.on("nametags") || !playerNametagsHidden;
			if (playerNametagsHidden && !Mods.on("nametags")) {
				Mods.setOn("nametags", true);
			}
			if (Mods.bool("nametags", "displayToggleMessage")) {
				actionBar(client, playerNametagsHidden ? "Player nametags hidden" : "Player nametags shown");
			}
		}
		nametagPlayerKeyWasDown = npDown;

		tickTabList(client);

		// Toggle Zoom: in toggle mode the key latches instead of holding. The
		// FOV easing itself lives in the world area's FOV hook (frame-side); here
		// we only resolve whether zoom is engaged and expose it as zoomActive.
		boolean zDown = client.currentScreen == null
				&& syncedKeyDown(client, zoomLink, OriginKeyBindings.zoom, "zoom", "key");
		boolean zTap = tapped(client, Mods.keyCode("zoom", "key"));
		if (Mods.on("zoom") && Mods.bool("zoom", "toggleZoom")) {
			if (zTap || (zDown && !zoomKeyWasDown)) {
				zoomToggled = !zoomToggled;
			}
		} else {
			zoomToggled = false;
		}
		zoomKeyWasDown = zDown;
		zoomActive = Mods.on("zoom") && (Mods.bool("zoom", "toggleZoom") ? zoomToggled : zDown);
		// The scroll-zoom depth resets once the zoom-out ease has finished (the FOV hook),
		// not here on the release tick: resetting here made the FOV jump mid-ease.

		// Zoomed Sensitivity: temporarily scale mouse sensitivity while zoomed so
		// aiming is steadier, restoring the player's own value the instant zoom ends.
		// Not while a menu is open: Options then shows (and saves) the player's own
		// sensitivity, and a change made there is what zoom scales once it closes.
		if (zoomActive && client.currentScreen == null) {
			if (!zoomSensApplied) {
				savedSensitivity = client.gameSettings.mouseSensitivity;
				zoomSensApplied = true;
			}
			double f = Mods.num("zoom", "sensitivity");
			zoomedSensitivity = (float) Math.max(0.0, Math.min(1.0, savedSensitivity * (f <= 0 ? 1.0 : f)));
			client.gameSettings.mouseSensitivity = zoomedSensitivity;
		} else if (zoomSensApplied) {
			client.gameSettings.mouseSensitivity = savedSensitivity;
			zoomSensApplied = false;
		}

		// Chunk borders toggle keybind (edge-triggered, ignored in screens).
		int cbKey = Mods.keyCode("chunkborders", "key");
		boolean cbDown = client.currentScreen == null && isRawKeyDown(cbKey);
		if (tapped(client, cbKey) || (cbDown && !chunkKeyWasDown)) {
			Mods.setOn("chunkborders", !Mods.on("chunkborders"));
		}
		chunkKeyWasDown = cbDown;

		// Toggle Sprint / Sneak. "Hold" mode = active only while the mod's key is
		// held; "Toggle" flips on the mod's key. Toggle happens ONLY on the mod's
		// assigned key — the vanilla sprint/sneak keys are never consumed, so
		// double-tap-W sprinting and hold-Ctrl / hold-Shift keep working normally.
		// While a toggle is on, the vanilla key simply reads as held
		// (KeyBindingMixin) so the game drives sprint/sneak itself.
		boolean toggleMod = Mods.on("togglesprint");
		boolean holdMode = Mods.mode("togglesprint", "mode").equals("Hold");
		// Spend both keys' taps every tick, toggle on or off: a Ctrl/Shift press made while a
		// toggle is off must not flip sprint/sneak on by itself when the toggle is turned on.
		boolean sprintTap = tapped(client, Mods.keyCode("togglesprint", "key"));
		boolean sneakTap = tapped(client, client.gameSettings.keyBindSneak.getKeyCode());
		if (toggleMod && Mods.bool("togglesprint", "sprint")) {
			// Read the key every tick, screens included: closing one with the key still held
			// must not count as a new press (Shift-click in the inventory, then E).
			boolean raw = isRawKeyDown(Mods.keyCode("togglesprint", "key"));
			boolean custom = client.currentScreen == null && raw;
			boolean edge = sprintTap || (custom && !sprintKeyWasDown);
			sprintKeyWasDown = raw;
			if (holdMode) {
				FEATURES.sprintToggledOn = custom;
			} else if (edge) {
				FEATURES.sprintToggledOn = !FEATURES.sprintToggledOn;
			}
		} else {
			FEATURES.sprintToggledOn = false;
		}

		if (toggleMod && Mods.bool("togglesprint", "sneak")) {
			// Toggle Sneak rides the player's own Sneak key (Controls), not the
			// Sprint key: sharing that one key made one press start sprint AND
			// crouch, and the crouch then ended the sprint. Read raw, so the
			// toggle's own "held" answer (KeyBindingMixin) never feeds back in.
			// Read the key every tick, screens included: closing one with the key still held
			// must not count as a new press (Shift-click in the inventory, then E).
			boolean raw = isRawKeyDown(client.gameSettings.keyBindSneak.getKeyCode());
			boolean custom = client.currentScreen == null && raw;
			boolean edge = sneakTap || (custom && !sneakKeyWasDown);
			sneakKeyWasDown = raw;
			if (holdMode) {
				FEATURES.sneakToggledOn = custom;
			} else if (edge) {
				FEATURES.sneakToggledOn = !FEATURES.sneakToggledOn;
			}
		} else {
			FEATURES.sneakToggledOn = false;
		}

		// Fly Boost: multiply flight speed, but ONLY in creative and only while
		// airborne -- it never touches survival movement, so it's a QoL tweak, not a
		// speed hack. It scales the speed in effect (vanilla's, or a server's /flyspeed)
		// and restores exactly that afterwards, never a hard-coded default. Spectator is
		// left alone: there the mouse wheel sets the flight speed, and a per-tick boost
		// overwrote every scroll.
		net.minecraft.entity.player.PlayerCapabilities abilities = player.capabilities;
		if (Mods.on("togglesprint") && Mods.bool("togglesprint", "flyBoost")
				&& abilities.isFlying && abilities.isCreativeMode && !player.isSpectator()) {
			float now = abilities.getFlySpeed();
			if (!flyBoostApplied || Math.abs(now - flyBoostSet) > 1.0e-6f) {
				flyBoostBase = now;   // first boosted tick, or the speed was changed by someone else
			}
			float mult = (float) Math.max(1.0, Mods.num("togglesprint", "flyBoostAmount"));
			flyBoostSet = flyBoostBase * mult;
			abilities.setFlySpeed(flyBoostSet);
			flyBoostApplied = true;
		} else if (flyBoostApplied) {
			if (Math.abs(abilities.getFlySpeed() - flyBoostSet) <= 1.0e-6f) {
				abilities.setFlySpeed(flyBoostBase);   // still ours: put the player's speed back
			}
			flyBoostApplied = false;
		}

		// Freelook: one key (default Left Alt), the same in the mod menu and in
		// Controls (syncedKeyDown). Hold = look around; release = snap back (the
		// player's real rotation is never touched — the world area's camera hook
		// renders OriginFreelookState instead). "Toggle Freelook" latches.
		// A window in the background gets no key presses: a key LWJGL still reports held
		// there is stale, so it never counts.
		boolean focused = org.lwjgl.opengl.Display.isActive();
		boolean keyDown = Mods.on("freelook") && client.currentScreen == null
				&& syncedKeyDown(client, freelookLink, OriginKeyBindings.freelook, "freelook", "key")
				&& focused;
		boolean press = keyDown && !freelookWasDown;
		// Alt+Tab back INTO the game: Alt can still be down when the window gets focus. A press
		// within ALT_TAB_TICKS of getting focus is ignored until that key is let go.
		freelookFocusTicks = focused ? Math.min(freelookFocusTicks + 1, ALT_TAB_TICKS + 1) : 0;
		if (press && freelookFocusTicks <= ALT_TAB_TICKS) {
			freelookIgnoreHold = true;
		}
		if (!keyDown) {
			freelookIgnoreHold = false;
		}
		boolean rawKeyDown = keyDown;
		if (freelookIgnoreHold) {
			keyDown = false;
			press = false;
		}
		freelookTicksSincePress = press ? 0 : Math.min(freelookTicksSincePress + 1, ALT_TAB_TICKS + 1);
		boolean freelookDown = Mods.bool("freelook", "toggle")
				? press != OriginFreelookState.active
				: keyDown;
		// Freelook switched off (or stepped aside for the player's own mod) mid-look: end
		// it and put the camera back, as Snaplook does. A toggled-on look used to stay on.
		if (!Mods.on("freelook")) {
			freelookDown = false;
		}
		// Alt+Tab: Left Alt is Freelook's default key, so switching windows pressed it. Focus
		// lost within ALT_TAB_TICKS of the press = the player left the game, not a look: end it
		// and put the view back (Toggle Freelook too, where that press would stay latched on).
		if (!focused && freelookTicksSincePress <= ALT_TAB_TICKS) {
			freelookDown = false;
			freelookSayPending = false;
		}
		// Hypixel bans freelook: there the key does nothing (an action-bar line says why)
		// and a toggled-on freelook from before the join ends at once. Gated here, where the
		// camera detach starts, so every camera hook stays inert.
		if ((freelookDown || OriginFreelookState.active)
				&& com.origin.client.client.mods.Hypixel.bansFreelook(client)) {
			if (OriginFreelookState.active) {
				com.origin.client.client.mods.Hypixel.sayFreelookOff(client);
			} else if (press) {
				freelookSayPending = true;
			}
			freelookDown = false;
		}
		// The line for a press waits FREELOOK_SAY_DELAY_TICKS: an Alt+Tab has lost focus by then and
		// stays quiet (it printed on every Alt+Tab on Hypixel).
		if (freelookSayPending && freelookTicksSincePress >= FREELOOK_SAY_DELAY_TICKS) {
			freelookSayPending = false;
			if (focused && com.origin.client.client.mods.Hypixel.bansFreelook(client)) {
				com.origin.client.client.mods.Hypixel.sayFreelookOff(client);
			}
		}
		if (freelookDown && !OriginFreelookState.active) {
			OriginFreelookState.cameraYaw = player.rotationYaw;
			OriginFreelookState.cameraPitch = player.rotationPitch;
			OriginFreelookState.active = true;
			// Third Person mode = Lunar-style orbit: jump to third person for
			// the hold and restore whatever perspective the player was in.
			// 1.8.9: thirdPersonView 0 = first person, 1 = behind, 2 = in front.
			if (Mods.mode("freelook", "listMode").equals("Third Person")) {
				// Snaplook engaged: take over the view IT would put back, so whichever is
				// released last restores the view from before either one started
				int before = com.origin.client.client.mods.Snaplook.handOver();
				savedPerspective = before >= 0 ? before : client.gameSettings.thirdPersonView;
				client.gameSettings.thirdPersonView = 1;
			}
		} else if (!freelookDown && OriginFreelookState.active) {
			OriginFreelookState.active = false;
			if (savedPerspective >= 0) {
				// Snaplook still engaged (Toggle Mode): it shows its view again and restores this later
				if (!com.origin.client.client.mods.Snaplook.takeBack(client, savedPerspective)) {
					client.gameSettings.thirdPersonView = savedPerspective;
				}
				savedPerspective = -1;
			}
		}
		freelookWasDown = rawKeyDown;   // the real key, so an ignored hold never re-presses

		// Smooth Camera Movement (zoom / freelook / snaplook): ride vanilla's cinematic
		// camera smoothing while either is engaged, then restore the player's own
		// setting the moment both release.
		boolean wantSmooth = (zoomActive && Mods.bool("zoom", "smoothCamera"))
				|| (OriginFreelookState.active && Mods.on("freelook") && Mods.bool("freelook", "smoothCamera"))
				|| snaplookWantsSmooth();
		if (wantSmooth && !smoothCamApplied) {
			savedSmoothCam = client.gameSettings.smoothCamera;
			client.gameSettings.smoothCamera = true;
			smoothCamApplied = true;
		} else if (!wantSmooth && smoothCamApplied) {
			client.gameSettings.smoothCamera = savedSmoothCam;
			smoothCamApplied = false;
		}
	}

	/** No player (left the world, title screen): ends Toggle Zoom / Toggle Freelook and puts
	 *  back what they swapped in -- the player's own sensitivity, smooth camera and view.
	 *  Each step only acts while something is applied, so ticking it costs a few checks. */
	private void releaseCameraMods(Minecraft client) {
		zoomToggled = false;
		zoomActive = false;
		zoomScrollFactor = 1.0;
		if (zoomSensApplied) {
			client.gameSettings.mouseSensitivity = savedSensitivity;
			zoomSensApplied = false;
		}
		if (OriginFreelookState.active) {
			OriginFreelookState.active = false;
			if (savedPerspective >= 0) {
				client.gameSettings.thirdPersonView = savedPerspective;
				savedPerspective = -1;
			}
		}
		if (smoothCamApplied) {
			client.gameSettings.smoothCamera = savedSmoothCam;
			smoothCamApplied = false;
		}
	}

	// Snaplook (world area) asks for cinematic smoothing while looking back.
	// Latched fail-soft: the world area may not have landed (or may throw).
	private boolean snaplookBroken = false;

	private boolean snaplookWantsSmooth() {
		if (snaplookBroken) {
			return false;
		}
		try {
			return com.origin.client.client.mods.Snaplook.wantsSmoothCamera();
		} catch (Throwable t) {
			snaplookBroken = true;
			return false;
		}
	}

	// Tab list — Origin drives visibility itself so it shows even on a solo local
	// server (vanilla refuses to). Holding the Player List key always shows it;
	// the Tab Editor mod adds sticky tap-to-lock + two-way keybind sync on top.
	// 1.8.9: both sides are LWJGL2 codes here; unbound is -1 on Origin's side and
	// KEY_NONE (0) on Minecraft's, so they are compared through tabCode().
	private void tickTabList(Minecraft client) {
		KeyBinding list = client.gameSettings.keyBindPlayerList;
		int mcTab = tabCode(list.getKeyCode());
		boolean rawTab = client.currentScreen == null && isRawKeyDown(mcTab);
		if (Mods.on("tablist")) {
			int ourTab = tabCode(Mods.keyCode("tablist", "tabKey"));
			if (!tabSyncInit) {
				// On first tick, adopt Minecraft's Player List binding as the source
				// of truth so the two always start in agreement.
				tabSyncInit = true;
				if (ourTab != mcTab) {
					Mods.set("tablist", "tabKey", mcTab);
					ourTab = mcTab;
				}
			} else if (ourTab != lastOurTabKey && ourTab != mcTab) {
				// Rebound in the Origin menu -> push to Minecraft's controls.
				client.gameSettings.setOptionKeyBinding(list, ourTab < 0 ? 0 : ourTab);
				KeyBinding.resetKeyBindingArrayAndHash();
				client.gameSettings.saveOptions();
				mcTab = ourTab;
			} else if (mcTab != lastMcTabKey && mcTab != ourTab) {
				// Rebound in Minecraft's controls -> pull into the Origin option.
				Mods.set("tablist", "tabKey", mcTab);
				ourTab = mcTab;
			}
			lastOurTabKey = ourTab;
			lastMcTabKey = mcTab;

			long now = System.currentTimeMillis();
			if (rawTab && !tabKeyWasDown) {
				tabPressAt = now;
			}
			if (!rawTab && tabKeyWasDown) {
				// Quick tap -> toggle the sticky lock; a longer hold-then-release just
				// ends the vanilla peek (sticky stays off).
				if (Mods.bool("tablist", "stickyToggle") && (now - tabPressAt) < 200) {
					tabStickyOn = !tabStickyOn;
				} else {
					tabStickyOn = false;
				}
			}
		} else {
			tabStickyOn = false;
			tabSyncInit = false;
		}
		tabKeyWasDown = rawTab;
		// Held -> always visible (even solo / mod off); sticky lock only with the mod on.
		tabListVisible = rawTab || OriginDevWorld.showTabList || (Mods.on("tablist") && tabStickyOn);
	}

	private static int tabCode(int lwjgl) {
		return lwjgl == 0 ? -1 : lwjgl;
	}

	/** Bookkeeping for one key that lives both in the mod menu and in Controls. */
	private static final class KeyLink {
		boolean init;
		int lastOurs = -1, lastMc = -1;
	}

	/**
	 * Zoom and Freelook each have ONE key, shown in two places: the mod menu's
	 * key row and Minecraft's Controls. They used to be two separate keys that
	 * both worked (Zoom was C twice), so rebinding one left the old key still
	 * zooming. Same rules as the Tab key sync (tickTabList): a rebind on either
	 * side is copied to the other. On the first tick Controls wins, unless
	 * Controls has no key there (Freelook's Controls entry started unbound) --
	 * then the mod menu's key is copied into Controls. 1.8.9: both sides are
	 * LWJGL2 codes with mouse buttons as -100 + button, compared via tabCode().
	 */
	private boolean syncedKeyDown(Minecraft client, KeyLink link, KeyBinding mapping, String modId, String option) {
		if (mapping == null) {
			return isRawKeyDown(Mods.keyCode(modId, option));
		}
		int mc = tabCode(mapping.getKeyCode());
		int ours = tabCode(Mods.keyCode(modId, option));
		if (!link.init) {
			link.init = true;
			if (mc == -1 && ours != -1) {
				mc = pushKey(client, mapping, ours);
			} else if (ours != mc) {
				Mods.set(modId, option, mc);
				ours = mc;
			}
		} else if (ours != link.lastOurs && ours != mc) {
			mc = pushKey(client, mapping, ours);          // rebound in the mod menu
		} else if (mc != link.lastMc && mc != ours) {
			Mods.set(modId, option, mc);                  // rebound in Controls
			ours = mc;
		}
		link.lastOurs = ours;
		link.lastMc = mc;
		return isRawKeyDown(ours);
	}

	private static int pushKey(Minecraft client, KeyBinding mapping, int key) {
		client.gameSettings.setOptionKeyBinding(mapping, key < 0 && key > -100 ? 0 : key);
		KeyBinding.resetKeyBindingArrayAndHash();
		client.gameSettings.saveOptions();
		return key;
	}

	// 1.16.5's displayClientMessage(text, true): the action bar
	// (GuiIngame.setRecordPlaying with isPlaying=false, what S02 type 2 uses).
	private static void actionBar(Minecraft client, String text) {
		try {
			client.ingameGUI.setRecordPlaying(new ChatComponentText(text), false);
		} catch (Throwable t) {
			// message only
		}
	}

	// Weather Changer: the visible weather is produced on READ by the world
	// area's weather hook (WeatherOverride) -- nothing here mutates real world
	// state. What stays here is Play Thunder Sounds: forcing the thunder level
	// alone never makes a sound (vanilla thunder rides real lightning bolts we
	// don't spawn), so play a rolling thunder clip on a gentle cadence instead.
	public void applyWeather(Minecraft client) {
		com.origin.client.client.mods.WeatherOverride.tick();   // Snow flag for WeatherRenderMixin
		if (!Mods.on("weather") || client.theWorld == null) {
			return;
		}
		String mode = Mods.mode("weather", "mode");
		boolean thunder = com.origin.client.client.mods.WeatherOverride.thunderOn(mode);
		if (thunder && Mods.bool("weather", "playThunderSounds") && client.thePlayer != null) {
			if (++thunderSoundTicks >= 300) {   // ~every 15 seconds
				thunderSoundTicks = 0;
				// 1.8.9: sounds are named strings; this is vanilla's thunder event.
				client.theWorld.playSound(client.thePlayer.posX, client.thePlayer.posY, client.thePlayer.posZ,
						"ambient.weather.thunder", 1.0f, 0.9f, false);
			}
		} else {
			thunderSoundTicks = 0;
		}
	}

	// Time Changer: slider (live), Use Real Current Time, +/- keybinds, and
	// Time Passage all resolve into one timeOverride that the world area reads.
	private void applyTimeChanger(Minecraft client) {
		if (!Mods.on("timechanger")) {
			return;
		}
		double base = Mods.num("timechanger", "time");
		if (Mods.bool("timechanger", "useRealTime")) {
			java.util.Calendar now = java.util.Calendar.getInstance();
			// noon IRL = noon in-game: 06:00 IRL maps to tick 0 (sunrise)
			base = ((now.get(java.util.Calendar.HOUR_OF_DAY) * 1000.0
					+ now.get(java.util.Calendar.MINUTE) * 1000.0 / 60.0) - 6000 + 24000) % 24000;
		}
		boolean inc = client.currentScreen == null && keyDownOrTapped(Mods.keyCode("timechanger", "increaseKey"));
		boolean dec = client.currentScreen == null && keyDownOrTapped(Mods.keyCode("timechanger", "decreaseKey"));
		if (((inc && !timeIncWasDown) || (dec && !timeDecWasDown)) && Mods.bool("timechanger", "useRealTime")) {
			// [ / ] with Use Real Time on: the real clock rewrote the time every tick, so the
			// keys did nothing. Switch it off (saved) and step from the time shown right now.
			Mods.set("timechanger", "useRealTime", false);
		}
		if (inc && !timeIncWasDown) {
			base = (base + 500) % 24000;
			Mods.set("timechanger", "time", base);
		}
		if (dec && !timeDecWasDown) {
			base = (base - 500 + 24000) % 24000;
			Mods.set("timechanger", "time", base);
		}
		timeIncWasDown = inc;
		timeDecWasDown = dec;
		if (Mods.bool("timechanger", "timePassage")) {
			// speed 1.0 = vanilla day speed (+1 tick per tick), kept transient
			// so it never spams config saves
			timeStep = Mods.num("timechanger", "speed");
			timePassageAccum = (timePassageAccum + timeStep) % 24000;
		} else {
			timeStep = 0;
			timePassageAccum = 0;
		}
		timeAtTick = (base + timePassageAccum) % 24000;
		timeOverride = timeAtTick;
	}

	/**
	 * Time Passage between two ticks (HudHooks.onRenderTick): without it the sun and the light jump 20 times a
	 * second at a high speed. `partial` = how far this frame is into the tick.
	 */
	public static void timePassageFrame(float partial) {
		if (timeStep > 0 && Mods.on("timechanger")) {
			timeOverride = (timeAtTick + timeStep * partial) % 24000;
		}
	}

	// Live sky while dragging the Time slider in the mod menu. applyTimeChanger
	// only runs per client tick (20x/sec), so the sky visibly stepped behind the
	// thumb; the menu calls this on every drag event instead. Use Real Current
	// Time ignores the slider there, so it ignores it here too.
	public static void previewTimeSlider(double time) {
		if (Mods.bool("timechanger", "useRealTime")) {
			return;
		}
		timeAtTick = (time + timePassageAccum) % 24000;
		timeOverride = timeAtTick;
	}

	// Chat options. 1.8.9: Scale rides vanilla's chatScale (re-wrapping the chat
	// when it changes, as the vanilla slider does). Background Opacity has no
	// vanilla option to ride on 1.8.9 -- chatOpacity fades the TEXT too, the very
	// mapping 1.16.5 warns against -- so it is applied per line by
	// GuiNewChatMixin through chatBackground(); chatOpacity is never touched.
	private void applyChat(Minecraft client) {
		boolean on = Mods.on("chat");
		if (on) {
			if (!chatApplied) {
				savedChatScale = client.gameSettings.chatScale;
				chatApplied = true;
			} else {
				adoptVanillaChat(client.gameSettings);
			}
			float scale = (float) Mods.num("chat", "scale");
			if (scale != appliedChatScale) {
				client.gameSettings.chatScale = scale;
				appliedChatScale = scale;
				refreshChat(client);
			}
		} else if (chatApplied) {
			client.gameSettings.chatScale = savedChatScale;
			chatApplied = false;
			appliedChatScale = -1f;
			refreshChat(client);
		}
	}

	/**
	 * GameSettingsZoomMixin, around every GameSettings.saveOptions(): true = the
	 * player's own chat scale in for the write (HEAD), false = the Chat mod's back
	 * after it (RETURN). options.txt only ever holds the player's own value -- the
	 * autosave used to write the mod's scale every time it saved. No re-wrap:
	 * the value is only swapped for the length of the write.
	 */
	// Zoom's lowered sensitivity and the smooth camera are Origin's values, never the
	// player's: every options.txt write (vanilla's screens, F11, the key sync) gets the
	// player's own for the length of the write, so a crash or a killed game mid-zoom
	// can't leave them in options.txt for Settings Sync to spread.
	private static void cameraOptionsForSave(net.minecraft.client.settings.GameSettings options, boolean playerValues) {
		if (zoomSensApplied) {
			options.mouseSensitivity = playerValues ? savedSensitivity : zoomedSensitivity;
		}
		if (smoothCamApplied) {
			options.smoothCamera = playerValues ? savedSmoothCam : true;
		}
	}

	public static void chatOptionsForSave(net.minecraft.client.settings.GameSettings options, boolean playerValues) {
		if (options != null) {
			cameraOptionsForSave(options, playerValues);   // the same save hooks (GameSettingsZoomMixin)
		}
		if (!chatApplied || options == null) {
			return;
		}
		if (playerValues) {
			adoptVanillaChat(options);   // a screen can save before the next tick
		}
		options.chatScale = playerValues ? savedChatScale : (float) Mods.num("chat", "scale");
	}

	// One setting, two places (MEDIA-2): moving Minecraft's own Chat Settings scale slider
	// while the Chat card is on sets the card's Scale (and the player's own, so options.txt
	// and turning the card off keep it). The card's Scale stops at 50%, so a smaller vanilla
	// scale shows as 50% while the card is on and comes back when it is turned off.
	private static void adoptVanillaChat(net.minecraft.client.settings.GameSettings options) {
		float scale = options.chatScale;
		if (appliedChatScale >= 0 && Math.abs(scale - appliedChatScale) > 1e-6f) {
			Mods.set("chat", "scale", Math.max(0.5, Math.min(1.0, (double) scale)));
			savedChatScale = scale;
			appliedChatScale = scale;
		}
	}

	private static void refreshChat(Minecraft client) {
		try {
			if (client.ingameGUI != null) {
				client.ingameGUI.getChatGUI().refreshChat();
			}
		} catch (Throwable t) {
			// lines re-wrap on the next message instead
		}
	}

	// Hitbox mod on = vanilla's F3+B boxes on (the world area restyles them).
	private void applyHitboxes(Minecraft client) {
		boolean on = Mods.on("hitboxes");
		if (on != hitboxesApplied) {
			client.getRenderManager().setDebugBoundingBox(on);
			hitboxesApplied = on;
		}
	}
}
