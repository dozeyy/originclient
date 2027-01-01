package com.origin.client.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.origin.client.client.gui.OriginModMenuScreen;
import com.origin.client.client.gui.OriginShaders;
import com.origin.client.client.mods.ChunkBorderRenderer;
import com.origin.client.client.mods.MotionBlur;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.util.KeyCodes;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

// Client entrypoint + per-tick feature hub. All feature state lives in the
// Mods registry (originclient-mods.json); the legacy FEATURES object stays
// only as the migration source and for its transient sprint/sneak state.
public class OriginClientMod implements ClientModInitializer {
	public static final OriginFeatures FEATURES = OriginConfig.load();

	private boolean freelookWasDown = false;
	private net.minecraft.client.CameraType savedPerspective = null;
	/** True while sneakKeyDown() reads the real Sneak key through isDown() (mouse binds),
	 *  so keyHeldByToggle() can't answer for it and the toggle never feeds itself. */
	private static boolean readingRealSneakKey = false;
	private boolean chatApplied = false;
	private double savedChatOpacity = 1.0, savedChatScale = 1.0;
	// What Origin last put into Minecraft's chat background opacity / scale (-1 = nothing yet):
	// a vanilla value that differs was moved by the player in Chat Settings (MEDIA-2).
	private double putChatOpacity = -1, putChatScale = -1;
	private boolean hitboxesApplied = false;
	private boolean chunkKeyWasDown = false;
	private boolean sprintKeyWasDown = false, sneakKeyWasDown = false;
	private boolean scoreboardKeyWasDown = false;
	private boolean fullbrightKeyWasDown = false;
	private boolean zoomKeyWasDown = false;
	private boolean timeIncWasDown = false, timeDecWasDown = false;
	// static so previewTimeSlider (called from the mod menu) can fold it in too.
	private static double timePassageAccum = 0;
	// Time Passage between ticks: the sky's time at the last tick and how far this tick moves it (0 = it doesn't).
	private static double timeAtTick = 6000, timeStep = 0;

	// Live time-changer output, read by LevelTimeMixin every frame.
	public static volatile double timeOverride = 6000;
	// Toggle-mode zoom latch. zoomActive = zoom is engaged this tick (the target
	// GameRendererMixin eases the FOV toward, frame-side). zoomScrollFactor is a
	// transient scroll-to-zoom multiplier, reset whenever zoom disengages.
	public static volatile boolean zoomToggled = false;
	public static volatile boolean zoomActive = false;
	public static volatile double zoomScrollFactor = 1.0;
	// The scroll-zoom depth as drawn (GameRendererMixin eases it, CameraMixin reads it).
	public static volatile double zoomScroll = 1.0;
	// Eased zoom progress (0 = off, 1 = fully zoomed): advanced once per frame by
	// GameRendererMixin, read by CameraMixin's calculateFov hook.
	public static volatile double zoomAnim = 0;
	// Edge-trigger for death waypoints: true while the player is alive, so a death
	// drops exactly one waypoint on the alive→dead transition.
	private boolean wasAlive = false;
	// Nametag toggle latches, read by EntityNametagMixin.
	public static volatile boolean nametagsHidden = false, playerNametagsHidden = false;
	// Whether the Tab Editor's custom player-list overlay should draw this frame. Set
	// each tick; read by GuiHudMixin. We drive our own visibility (not vanilla's,
	// which refuses to show the list on a solo local server) so it also previews in
	// single-player and never double-draws with vanilla (PlayerTabOverlayMixin cancels).
	public static volatile boolean tabListVisible = false;
	private boolean nametagAllKeyWasDown = false, nametagPlayerKeyWasDown = false;
	// Tab Editor: sticky tap-vs-hold state + two-way keybind sync bookkeeping.
	private boolean tabKeyWasDown = false;
	private boolean tabStickyOn = false;
	private long tabPressAt = 0;
	private boolean tabSyncInit = false;
	private int lastOurTabKey = -1, lastMcTabKey = -1;
	// Zoomed Sensitivity + Smooth Camera (zoom/freelook) save-and-restore state.
	private boolean zoomSensApplied = false;
	private double savedSensitivity = 0.5;
	private double zoomedSensitivity = 0.5;
	private boolean smoothCamApplied = false;
	private boolean savedSmoothCam = false;
	// Fly Boost restore latch + thunder-sound cadence counter.
	private boolean flyBoostApplied = false;
	// Fly Boost's own numbers: the speed in effect before boosting (what comes back when the
	// boost ends) and the boosted speed it last set (a different reading = someone else,
	// e.g. a server plugin, changed the speed meanwhile, and that becomes the new base).
	private float flyBoostBase, flyBoostSet;
	private int thunderSoundTicks = 0;

	// JEI bundled here is jei 31.17.0.93 for 26.3 (see gradle.properties). If
	// a player drops a different JEI in, Fabric loads the higher version and ours is
	// shadowed. A player's own JEI jar no longer gets a "remove that jar" nag: Origin
	// steps aside for it (StepAside, the "jei" row) and the JEI card says so.
	// jeiNoticeShown gates the one-time in-world hint.
	private static final String BUNDLED_JEI = "31.17.0.93";
	private boolean jeiNoticeShown = false;

	@Override
	public void onInitializeClient() {
		// Which of Origin's mods step aside for the player's own (freecam -> Freelook,
		// a player's JEI -> Origin's JEI switch, ...). First, before anything reads Mods.on.
		com.origin.client.client.mods.StepAsideDetect.run();
		OriginDevShots.applyStyleOverride();   // dev-only (env ORIGIN_SHOTS_STYLE); no-op for players
		// FIRST world-render registration: every later COLLECT_SUBMITS listener
		// (Origin's overlays, Social, WorldEdit CUI, Team View) records into
		// OriginRenderTypes, which submits to the collector remembered here.
		LevelRenderEvents.COLLECT_SUBMITS.register(com.origin.client.client.render.OriginRenderTypes::beginFrame);
		// Waypoints, party pings, WorldEdit CUI and Chunk Borders stay above an Iris
		// pack's clouds / fog: banked in the level pass, drawn after the pack's
		// composite (render/AfterShadersPass). Shaders off: unchanged.
		com.origin.client.client.render.AfterShadersPass.init();
		OriginKeyBindings.register();
		OriginShaders.register();
		// Lunar-parity mods' own pipelines (saturation glow, shine, glint, CUI).
		com.origin.client.client.render.LunarPipelines.register();
		// Origin's own textures + metadata decode in the startup reload's prepare
		// stage, on its worker threads, instead of on the render thread at first draw.
		OriginAssets.register();
		ClientTickEvents.END_CLIENT_TICK.register(this::onEndTick);
		// Tells Origin Launcher the game is past its loading screen (OriginHandoff).
		ClientTickEvents.END_CLIENT_TICK.register(OriginHandoff::tick);
		// Vanilla options save the moment they change (Settings Sync needs it).
		OptionsAutosave.register();
		// The Chat mod's values, Zoom's sensitivity and the smooth camera are never written
		// to options.txt: every save swaps the player's own in for the write (OptionsSaveMixin).
		OptionsAutosave.addSwap(new OptionsAutosave.Swap() {
			@Override
			public void playerValues(net.minecraft.client.Options options) {
				cameraOptionsForSave(options, true);
				if (chatApplied) {
					adoptVanillaChat(options);   // a screen can save before the next tick
					putPlayerChatValues(options);
				}
			}

			@Override
			public void originValues(net.minecraft.client.Options options) {
				cameraOptionsForSave(options, false);
				if (chatApplied) {
					putChatValues(options);
				}
			}
		});
		// Team View, Discord presence (always on) and Hypixel register their own events.
		com.origin.client.client.mods.ServerMods.register();
		// Saturation mod's food tooltip ("Hunger +3, Saturation +3.6").
		com.origin.client.client.mods.SaturationOverlay.registerTooltip();

		// Warn if a player's own JEI overrides the bundled one. Whether the JEI methods
		// Origin hooks still exist is checked earlier, at mixin load (compat/CompatGates,
		// the sig jei lines). Wrapped so it can never fail client init.
		try {
			detectForeignJei();
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: JEI startup checks failed", t);
		}
		// WorldEdit CUI: its own plugin channel, tick and world-render hooks (fail-soft inside).
		com.origin.client.client.worldedit.WorldEditCui.init();
		// Origin originals: Portal Calculator hooks its own client tick (fail-soft inside).
		com.origin.client.client.mods.PortalCalc.init();
		// FPS Coach (Origin original): its own tick + per-frame hooks (fail-soft inside).
		com.origin.client.client.mods.FpsCoach.register();
		// Lunar parity, batch 3a: Auto GG's chat listeners and the Screenshot
		// chat buttons' click hook (both Fabric API events, fail-soft).
		try {
			com.origin.client.client.mods.AutoGG.register();
			com.origin.client.client.mods.ScreenshotChat.register();
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: chat/screenshot hooks failed to register", t);
		}
		// Cosmetics bought in the Origin Store (docs/STORE.md): the service
		// client (background thread, fail-soft), the data-driven model layer
		// (hats, masks, wings, backpacks) on every player model, and the menu
		// theme. Capes ride vanilla's cape slot (CosmeticCapeMixin).
		// The player renderer is AvatarRenderer (1.21.11+); 26.2's Fabric API names
		// the callback LivingEntityRenderLayerRegistrationCallback.
		try {
			com.origin.client.client.cosmetics.CosmeticsService.start();
			com.origin.client.client.cosmetics.CosmeticEffects.register();
			com.origin.client.client.theme.ThemeManager.register();
			net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback.EVENT.register(
					(type, renderer, helper, ctx) -> {
						if (renderer instanceof net.minecraft.client.renderer.entity.player.AvatarRenderer<?> player) {
							helper.register(new com.origin.client.client.cosmetics.CosmeticLayer(player));
						}
					});
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: cosmetics failed to start", t);
		}
		// Friends, chat and parties (docs/SOCIAL.md): the service client (background
		// thread, fail-soft), its tick / world / toast-click hooks and /originpc.
		try {
			com.origin.client.client.social.Social.init();
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: friends failed to start", t);
		}
		// Reconnect on the disconnect screen (kick / lost connection): same server, one click.
		try {
			com.origin.client.client.gui.ReconnectButton.register();
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: Reconnect button failed to start", t);
		}
		// Single authoritative autosave when the player leaves the game (quit to
		// desktop / window close). Mod + HUD settings already save eagerly on
		// every change; this flushes all three stores once on exit so nothing is
		// ever lost — including vanilla game options, which the mod otherwise
		// never writes. Per-version isolation is automatic: options.txt and the
		// config/ dir both live inside this version's own instance folder.
		ClientLifecycleEvents.CLIENT_STOPPING.register(this::onClientStopping);
		// DIAGNOSTIC (2026-07-23, invisible MSDF text bug — task 14): installs
		// LWJGL's GL_KHR_debug message callback so the GPU driver's OWN compile/
		// link/draw errors print straight to the console, instead of relying on
		// only whatever Mojang's own code happens to log. Must run AFTER the GL
		// context exists (onInitializeClient() runs before the window/context
		// are created), so this is deferred to CLIENT_STARTED.
		//
		// OFF BY DEFAULT (2026-07-26). This shipped enabled, and a KHR_debug
		// callback is SYNCHRONOUS: the driver calls back on every message, which
		// forces validation work and serialisation into the GL command stream for
		// the entire session — a permanent cost on the render thread paid by every
		// player, for output only a developer reads. Re-enable when debugging with:
		//     -Dorigin.gldebug=true
		// DEV-ONLY (2026-07-27): arms the F8 cubemap grabber used to author the
		// Origin title-screen panorama. Same off-by-default shape as gldebug
		// below -- nothing registers, and the class never loads, for a player.
		//     -Dorigin.panoramacapture=true
		if (Boolean.getBoolean("origin.panoramacapture")) {
			com.origin.client.client.dev.PanoramaCapture.register();
		}
		if (Boolean.getBoolean("origin.gldebug")) {
			ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
				try {
					org.lwjgl.opengl.GLUtil.setupDebugMessageCallback();
					com.origin.client.OriginClient.LOGGER.info("Origin DEBUG: GL debug message callback installed");
				} catch (Throwable t) {
					com.origin.client.OriginClient.LOGGER.warn("Origin DEBUG: GL debug callback setup failed (driver may not support it)", t);
				}
			});
		}
		// Origin's HUD is drawn from GuiHudMixin (Gui.render RETURN, high order)
		// instead of HudRenderCallback so it always lands on top of any other
		// mod's HUD — see that mixin for why the callback can't guarantee this.

		// Inject a "Download Shaders" button into Iris's own shader menu so the
		// whole shader flow lives where Sodium/Iris users already look — no tab
		// in the mod menu. Detected by class name (no compile dep on Iris),
		// added via Fabric's screen API (no Iris mixin to break on updates).
		// IrisScreenHook also points Iris 1.8+'s own big "Download Shaders" row
		// (a link to modrinth.com) at the same browser, shows the corner button
		// only while that row doesn't, and hides it under Iris's Hide GUI.
		net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (screen.getClass().getName().contains("ShaderPackScreen")) {
				net.minecraft.network.chat.Component label = net.minecraft.network.chat.Component.literal("Download Shaders");
				Runnable openBrowser = () -> client.gui.setScreen(
						new com.origin.client.client.shaders.ShaderBrowserScreen(screen));
				com.origin.client.client.shaders.IrisScreenHook.attach(screen,
						net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen), label,
						() -> new com.origin.client.client.shaders.OriginShaderButton(6, 6, 120, 20, label,
								b -> openBrowser.run()),
						openBrowser);
			}
		});
		// Shader Performance Mode changes from any path (toggle, reset arrow,
		// Profiles, FPS Coach, Settings Sync) rebuild an active pack's pipeline.
		com.origin.client.client.shaders.IrisBridge.watchShaderPerformanceMode();
		// Resource Pack Hub: a "Browse Packs" button on Minecraft's own Resource
		// Packs screen (the data-pack screen is the same class, so match on its
		// title key). The hub applies its staged edits to this screen's list once
		// it has re-initialised on return (onPackScreenInit). Uninstalls that had
		// to wait for Minecraft to release a pack finish at startup / after reloads.
		com.origin.client.client.packs.PackHub.register();
		net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (screen instanceof net.minecraft.client.gui.screens.packs.PackSelectionScreen
					&& screen.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc
					&& "resourcePack.title".equals(tc.getKey())) {
				com.origin.client.client.packs.ResourcePackHubScreen.onPackScreenInit(screen);
				var buttons = net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen);
				net.minecraft.network.chat.Component label =
						net.minecraft.network.chat.Component.literal("Browse Packs");
				boolean present = buttons.stream().anyMatch(w ->
						w instanceof net.minecraft.client.gui.components.Button b
								&& label.equals(b.getMessage()));
				if (!present) {
					buttons.add(new com.origin.client.client.shaders.OriginShaderButton(6, 6, 120, 20, label,
							b -> client.gui.setScreen(new com.origin.client.client.packs.ResourcePackHubScreen(screen))));
				}
			}
		});
		// Vanilla's per-frame "draw the block outline?" flag, for the outline draw
		// below (see BlockOverlayRenderer.outlineAllowedThisFrame). 26.2: the
		// extraction context has no blockOutlines(); vanilla extracts an outline
		// state only when it will draw one.
		LevelRenderEvents.END_EXTRACTION.register(context ->
				com.origin.client.client.mods.BlockOverlayRenderer.outlineAllowedThisFrame =
						context.levelState().blockOutlineRenderState != null);
		// 26.2: every Origin world overlay is SUBMITTED for the frame from
		// COLLECT_SUBMITS (OriginRenderTypes records, then submits custom geometry).
		LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
			try {
				boolean bank = com.origin.client.client.render.AfterShadersPass.bankBegin();   // shaders on: drawn after the pack's clouds
				try {
					ChunkBorderRenderer.render(context);
				} finally {
					com.origin.client.client.render.AfterShadersPass.bankEnd(bank);
				}
			} catch (Throwable t) {
				// overlay must never take the frame down
			}
			try {
				boolean bank = com.origin.client.client.render.AfterShadersPass.bankBegin();   // shaders on: drawn after the pack's clouds
				try {
					com.origin.client.client.waypoints.WaypointRenderer.render(context);
				} finally {
					com.origin.client.client.render.AfterShadersPass.bankEnd(bank);
				}
			} catch (Throwable t) {
				// waypoints must never take the frame down
			}
			try {
				com.origin.client.client.mods.BlockOverlayRenderer.renderFromWorldEvent(context);
			} catch (Throwable t) {
				// outline must never take the frame down
			}
		});
		// Pause menu "Mods | Origin" row (Will, 2026-11-04; addPauseModsRow). Mod Menu adds its
		// own "Mods" button from its AFTER_INIT listener and the order between mods' listeners is
		// not fixed, so the row is built once per init, right before the first frame is extracted: every listener has
		// run by then, and that frame already shows the row (afterExtract drew one frame without it, then jumped).
		net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (screen instanceof net.minecraft.client.gui.screens.PauseScreen) {
				final boolean[] built = {false};
				net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.beforeExtract(screen).register((s, g, mx, my, tick) -> {
					if (!built[0]) {
						built[0] = true;
						addPauseModsRow(client, s);
					}
				});
			}
		});
		// Potion Effects "Show In Inventory": the HUD pass is skipped while a
		// container screen is open, so draw the potion element over it here.
		net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen) {
				net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.afterExtract(screen).register((s, g, mx, my, tick) -> {
					if (Mods.on("potionhud") && Mods.bool("potionhud", "showInInventory")) {
						com.origin.client.client.hud.HudElements.renderInInventory(g);
					}
				});
			}
		});
		// NO HUD hook over the Origin mod menu (removed 2026-10-11). On 1.21.11
		// GameRenderer.render still runs Gui.render (-> GuiHudMixin -> renderAll)
		// every in-world frame BEFORE the open screen draws, so the HUD already
		// sits behind the menu and live-previews toggles there. A second
		// afterRender pass drew the whole HUD again ON TOP of the menu (Will's
		// call: the HUD always stays behind menus, even hidden behind the card).
		// Block Outline + Overlay draws from the COLLECT_SUBMITS hook above
		// (BlockOverlayRenderer.renderFromWorldEvent); LevelRendererMixin only
		// cancels vanilla's outline. The Fabric BEFORE_BLOCK_OUTLINE event proved
		// fragile here, so there is deliberately no registration for it.
	}

	// Lunar parity, batch 3a (chat / server): per-tick work. Each in its own
	// try so one mod failing never stops the others or the client tick. Runs
	// before the no-player return: Nick Hider and Screenshot work on menus too.
	private static void tickLunarBatch3a(Minecraft client) {
		try {
			com.origin.client.client.mods.AutoTextHotkey.tick(client);
		} catch (Throwable t) {
			// hotkeys just don't fire this tick
		}
		try {
			com.origin.client.client.mods.AutoGG.tick(client);
		} catch (Throwable t) {
			// a pending gg is dropped at worst
		}
		try {
			com.origin.client.client.mods.NickHider.tick(client);
		} catch (Throwable t) {
			// names keep their last mapping
		}
		try {
			com.origin.client.client.mods.Quickplay.tick(client);
		} catch (Throwable t) {
			// keys just don't fire this tick
		}
		try {
			com.origin.client.client.mods.ScreenshotChat.tick(client);
		} catch (Throwable t) {
			// key just doesn't fire this tick
		}
	}

	// Flush everything to disk once, when Minecraft is shutting down. Each
	// store is saved in its own try so a failure in one never blocks the
	// others, and nothing here is allowed to throw into the shutdown path.
	private void onClientStopping(Minecraft client) {
		try {
			// a slider mid-drag or a half-typed text field in the mod menu
			if (client.gui.screen() instanceof com.origin.client.client.gui.OriginModMenuScreen) {
				((com.origin.client.client.gui.OriginModMenuScreen) client.gui.screen()).commitPendingEdits();
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: failed to keep the mod menu's last edit on exit", t);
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
			if (client.options != null) {
				// quitting mid-zoom: write the player's own values, not Zoom's
				if (zoomSensApplied) {
					OptionsAutosave.originSet(client.options.sensitivity(), savedSensitivity);
					zoomSensApplied = false;
				}
				if (smoothCamApplied) {
					client.options.smoothCamera = savedSmoothCam;
					smoothCamApplied = false;
				}
				client.options.save();        // vanilla game options -> options.txt
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("Origin: failed to save game options on exit", t);
		}
	}

	/**
	 * The pause menu's "Mods | Origin" row (Will, 2026-11-04): "Mods" opens the player's full mod list
	 * with each mod's settings (Mod Menu's, gui/PlayerModList), "Origin" opens Origin's own menu: the
	 * same pair as the title screen. The row takes the slot of Mod Menu's own "Mods" button, which it
	 * replaces (any other Mod Menu entry on this screen goes too: one way in); with no Mod Menu button,
	 * the Send Feedback | Report Bugs row that Mod Menu itself replaces by default, or, where those
	 * are small icons (26.x), a new full-width row above them. Fail-soft: a surprise leaves the menu
	 * as it was.
	 */
	private static void addPauseModsRow(Minecraft client, net.minecraft.client.gui.screens.Screen pause) {
		try {
			java.util.List<net.minecraft.client.gui.components.AbstractWidget> buttons = net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(pause);
			java.util.List<net.minecraft.client.gui.components.AbstractWidget> gone = new java.util.ArrayList<>();
			net.minecraft.client.gui.components.AbstractWidget slot = null, feedback = null, bugs = null, options = null, wide = null;
			String feedbackLabel = net.minecraft.client.resources.language.I18n.get("menu.sendFeedback");
			String bugsLabel = net.minecraft.client.resources.language.I18n.get("menu.reportBugs");
			String optionsLabel = net.minecraft.client.resources.language.I18n.get("menu.options");
			for (net.minecraft.client.gui.components.AbstractWidget w : buttons) {
				String label = w.getMessage().getString();
				if (com.origin.client.client.gui.PlayerModList.isModMenuButton(w, label)) {
					gone.add(w);
					if (slot == null && w.getWidth() >= 40) {
						slot = w;   // its wide row; Mod Menu's narrow icon style is too small for two labels
					}
				} else if (feedbackLabel.equals(label)) {
					feedback = w;
				} else if (bugsLabel.equals(label)) {
					bugs = w;
				} else if (optionsLabel.equals(label)) {
					options = w;
				}
				// Buttons only: since 1.20.2 the screen's "Game Menu" title is a screen-wide StringWidget,
				// which would otherwise become the template (a 9 px row at x=0 under everything).
				if (w instanceof net.minecraft.client.gui.components.Button
						&& (wide == null || w.getWidth() > wide.getWidth())) {
					wide = w;   // a full-width row (Back to Game): the template for an inserted row
				}
			}
			int x, y, width, height;
			// Vanilla's pause columns sit 8 px apart on every version (two 98s in a 204 row).
			int gap = 8;
			if (slot != null) {
				x = slot.getX();
				y = slot.getY();
				width = slot.getWidth();
				height = slot.getHeight();
			} else if (feedback != null && bugs != null
					&& Math.max(feedback.getX() + feedback.getWidth(), bugs.getX() + bugs.getWidth()) - Math.min(feedback.getX(), bugs.getX()) >= 150) {
				// the classic two-button Send Feedback | Report Bugs row (26.x shrank them to icons: below)
				x = Math.min(feedback.getX(), bugs.getX());
				y = feedback.getY();
				width = Math.max(feedback.getX() + feedback.getWidth(), bugs.getX() + bugs.getWidth()) - x;
				height = feedback.getHeight();
				gone.add(feedback);
				gone.add(bugs);
			} else {
				// No such row (26.x's feedback/bugs are small icons, kept): a new full-width row goes in
				// above the feedback icons (or Options), and every row from there moves down one step.
				net.minecraft.client.gui.components.AbstractWidget anchor = feedback != null ? feedback : options;
				if (anchor == null || wide == null) {
					return;   // no place found: the menu stays as it is
				}
				int top = anchor.getY();
				int above = Integer.MIN_VALUE;
				for (net.minecraft.client.gui.components.AbstractWidget w : buttons) {
					if (w.getY() + w.getHeight() <= top) {
						above = Math.max(above, w.getY() + w.getHeight());
					}
				}
				int rowGap = above == Integer.MIN_VALUE ? 4 : top - above;   // the menu's own row spacing
				x = wide.getX();
				y = top;
				width = wide.getWidth();
				height = wide.getHeight();
				for (net.minecraft.client.gui.components.AbstractWidget w : buttons) {
					if (w.getY() >= top) {
						w.setY(w.getY() + height + rowGap);
					}
				}
			}
			for (net.minecraft.client.gui.components.AbstractWidget w : gone) {
				int i = buttons.indexOf(w);
				if (i >= 0) {
					buttons.remove(i);
				}
			}
			int half = (width - gap) / 2;
			buttons.add(net.minecraft.client.gui.components.Button.builder(net.minecraft.network.chat.Component.literal("Mods"),
					b -> client.gui.setScreen(com.origin.client.client.gui.PlayerModList.screen(pause))).bounds(x, y, half, height).build());
			buttons.add(net.minecraft.client.gui.components.Button.builder(net.minecraft.network.chat.Component.literal("Origin"),
					b -> client.gui.setScreen(new com.origin.client.client.gui.OriginModMenuScreen(pause, null))).bounds(x + width - half, y, half, height).build());
		} catch (Throwable t) {
			// the pause menu stays as it was
		}
	}

	/**
	 * A press of an Origin toggle key since the last tick, outside screens (util/KeyTaps,
	 * G121-7): a tap that went down and up between two ticks is never "down" when the tick
	 * reads the key, so the toggles also ask this. Call it every tick, first in the
	 * condition, so a press is spent on that tick (two reads of one press = one toggle).
	 */
	private static boolean tapped(Minecraft client, int glfwKey) {
		return com.origin.client.client.util.KeyTaps.consume(glfwKey) && client.gui.screen() == null;
	}

	/** True while realDayTime reads the clock: LevelTimeMixin then leaves it alone. */
	public static volatile boolean readingRealTime = false;

	/** The world's real time-of-day ticks (overworld clock), past the Time Changer. */
	public static long realDayTime(net.minecraft.world.level.Level level) {
		readingRealTime = true;
		try {
			return level.getOverworldClockTime();
		} finally {
			readingRealTime = false;
		}
	}

	/** Raw key state for the mod-menu's rebindable keys. 26.3: an SDL scancode, which is
	 *  what Mods.keyCode hands out (util/KeyCodes converts from the file's GLFW codes). */
	/** Mouse button b (0 = left, 3 = Mouse 4) held right now, read raw like the keys.
	 *  26.3 runs on SDL3: SDL numbers buttons 1 = left, 2 = middle, 3 = right, 4/5 = the
	 *  side buttons, and SDL_GetMouseState's mask has bit (n - 1) for button n. */
	private static boolean isMouseButtonDown(int button) {
		try {
			int sdl = button == 1 ? 3 : button == 2 ? 2 : button + 1;
			int mask = org.lwjgl.sdl.SDLMouse.SDL_GetMouseState((java.nio.FloatBuffer) null, (java.nio.FloatBuffer) null);
			return (mask & (1 << (sdl - 1))) != 0;
		} catch (Throwable t) {
			return false;
		}
	}

	/** The Open Mod Menu key from Controls (Right Shift by default) as a keyboard key code, or 0 when it is
	 *  unbound or a mouse button. The Origin menu and Edit HUD close on the same key that opens them: they
	 *  used to close on Right Shift only, so a player who moved the menu to another key couldn't close it
	 *  with that key, and Right Shift still closed it. */
	public static int modMenuKey() {
		try {
			int code = bindCode(net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(OriginKeyBindings.openModMenu));
			return code > 0 ? code : 0;
		} catch (Throwable t) {
			return InputConstants.KEY_RSHIFT;   // fail soft: the default key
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

	public static boolean isRawKeyDown(int glfwKey) {
		if (com.origin.client.client.util.KeyCodes.isMouse(glfwKey)) {
			return isMouseButtonDown(com.origin.client.client.util.KeyCodes.mouseButton(glfwKey));   // an Origin key on a mouse button (JG-4)
		}
		if (glfwKey <= 0) {
			return false;
		}
		try {
			boolean down = InputConstants.isKeyDown(glfwKey); // 26.3 (SDL3): no window argument
			// F3+B, F3+G ... are vanilla's debug combos: a key pressed while F3 was held never
			// drives an Origin feature, even if F3 is let go first (util/KeyTaps, BMOD-1).
			return down && !com.origin.client.client.util.KeyTaps.inF3Combo(glfwKey, down);
		} catch (Throwable t) {
			return false;
		}
	}

	/**
	 * True while Toggle Sprint is engaged -- SprintKeyMixin then reports the
	 * vanilla sprint key as held, so the GAME starts the sprint itself, at the
	 * exact point in the tick it normally would.
	 *
	 * That is what gives the toggle its memory. A screen, a pause, a server hop
	 * or a wall bump ends the sprint exactly the way vanilla always did, and
	 * vanilla re-starts it on the first tick the player is moving again -- so it
	 * never needs re-toggling; only an un-toggle turns it off. Every vanilla
	 * rule stays in force too: no sprinting inside a screen, at low hunger, or
	 * while eating/blocking.
	 *
	 * Toggle Sneak works the same way on the Sneak key (keyShift). It used to call
	 * player.setShiftKeyDown(true), but LocalPlayer.isShiftKeyDown() reads the tick's
	 * Input, which KeyboardInput builds from keyShift.isDown() -- so the server never
	 * saw a sneak: edges weren't safe and shift-placing against a chest opened it.
	 * Now the Sneak key reads as held and vanilla sneaks (client and server) itself.
	 */
	public static boolean keyHeldByToggle(net.minecraft.client.KeyMapping key) {
		if ((!FEATURES.sprintToggledOn && !FEATURES.sneakToggledOn) || readingRealSneakKey) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.options == null) {
			return false;
		}
		if (mc.gui.screen() != null) {
			return false;   // vanilla releases every key in a screen; don't lie to it
		}
		if (!Mods.on("togglesprint")) {
			return false;
		}
		if (key == mc.options.keySprint) {
			return FEATURES.sprintToggledOn && Mods.bool("togglesprint", "sprint");
		}
		if (key == mc.options.keyShift) {
			return FEATURES.sneakToggledOn && Mods.bool("togglesprint", "sneak");
		}
		return false;
	}

	/** Dev-only boot-smoke marker (env ORIGIN_SMOKE, set by tools/boot-smoke/smoke.py): pending until the title screen is first up. */
	private static boolean smokeTitlePending = System.getenv("ORIGIN_SMOKE") != null;
	/** Dev-only in-world smoke step (env ORIGIN_SMOKE_WORLD = shots dir, smoke.py --inworld): after the title marker,
	 *  OriginDevWorld.inWorldTick enters a flat world, shoots the HUD and the Mod Menu, and Saves and Quits. */
	private static final String SMOKE_WORLD_DIR = System.getenv("ORIGIN_SMOKE") != null ? System.getenv("ORIGIN_SMOKE_WORLD") : null;

	private void onEndTick(Minecraft client) {
		// boot-smoke's "ready" = the title screen really reached (not just GL up). Players never set ORIGIN_SMOKE.
		if (smokeTitlePending && client.gui.overlay() == null && client.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen) {
			smokeTitlePending = false;
			com.origin.client.OriginClient.LOGGER.info("[origin-smoke] title screen reached");
		}
		// 26.3 (SDL3): typed letters reach Origin's own text fields only with text input on.
		com.origin.client.client.gui.OriginTextFocus.tick(client);
		// Dev-only screenshot matrix (env ORIGIN_SHOTS) — see OriginDevShots.
		if (OriginDevShots.enabled()) {
			OriginDevShots.tick(client);
		} else if (SMOKE_WORLD_DIR != null && !smokeTitlePending) {
			OriginDevWorld.inWorldTick(client, SMOKE_WORLD_DIR, () -> {
			});
		}
		// Right Shift opens the mod menu (the screen itself closes on the
		// same key or Esc, with the reversed slide).
		// Right Shift opens the quick HUD-edit screen (drag/resize elements
		// directly, ORIGIN logo, dark MODS button into the full grid).
		while (OriginKeyBindings.openModMenu.consumeClick()) {
			if (client.gui.screen() == null) {
				client.gui.setScreen(new com.origin.client.client.hud.HudEditorScreen(true));
			}
		}

		// Copy Coordinates: press the (unbound-by-default) key to drop your XYZ on
		// the clipboard -- any time you're in a world, Coordinates HUD on or off.
		while (OriginKeyBindings.copyCoords.consumeClick()) {
			LocalPlayer p = client.player;
			if (p != null) {
				String c = p.blockPosition().getX() + ", " + p.blockPosition().getY() + ", " + p.blockPosition().getZ();
				client.keyboardHandler.setClipboard(c);
				p.sendOverlayMessage(net.minecraft.network.chat.Component.literal("Copied coordinates: " + c));
			}
		}

		// Waypoints — three activation paths (in addition to the mod-card ENABLED
		// toggle and the in-menu toggle in WaypointScreen).
		while (OriginKeyBindings.waypointToggle.consumeClick()) {
			Mods.setOn("waypoints", !Mods.on("waypoints"));
		}
		while (OriginKeyBindings.waypointMenu.consumeClick()) {
			if (client.gui.screen() == null) {
				client.gui.setScreen(new com.origin.client.client.waypoints.WaypointScreen());
			}
		}
		while (OriginKeyBindings.waypointCreate.consumeClick()) {
			// Opens the Waypoints screen straight into a fresh Create form.
			if (client.gui.screen() == null) {
				client.gui.setScreen(new com.origin.client.client.waypoints.WaypointScreen(true));
			}
		}
		// Death waypoint: drop one on the alive→dead transition (edge-triggered).
		LocalPlayer wp = client.player;
		boolean dead = wp != null && (wp.isDeadOrDying() || wp.getHealth() <= 0f);
		if (dead && wasAlive && Mods.on("waypoints") && Mods.bool("waypoints", "deathWaypoints")) {
			var bp = wp.blockPosition();
			com.origin.client.client.waypoints.Waypoints.onDeath(bp.getX(), bp.getY(), bp.getZ(),
					com.origin.client.client.waypoints.Waypoints.currentDim());
		}
		wasAlive = wp != null && !dead;

		applyChat(client);
		applyHitboxes(client);
		applyWeather(client);
		applyTimeChanger(client);
		GeneralSettings.tick(client);
		MotionBlur.tick(client);
		try {
			com.origin.client.client.cosmetics.CosmeticEffects.tick(client);
		} catch (Throwable ignored) {
			// fail soft: released on the next world instead
		}
		// Snaplook ticks before the no-player return so leaving a world mid-look
		// still restores the saved camera view.
		com.origin.client.client.mods.Snaplook.tick(client);

		// Lunar-parity readouts' per-tick state (Stopwatch keys, Ping samples,
		// Combo/Reach hit confirmation). Fail-soft: a HUD readout must never be
		// able to throw out of the client tick.
		try {
			com.origin.client.client.mods.Stopwatch.tick(client);
			com.origin.client.client.mods.PingSampler.tick(client);
			com.origin.client.client.mods.CombatStats.tick(client);
			com.origin.client.client.minimap.MinimapHud.tick(client);   // zoom / full-map keys, auto cave mode
		} catch (Throwable t) {
			// keep ticking; the readouts just hold their last value
		}
		tickLunarBatch3a(client);

		// Zoom and Freelook: one key each, the Origin menu's and Controls' kept equal.
		zoomKeyCode = syncKey(client, OriginKeyBindings.zoom, "zoom", "key", zoomKeySync);
		freelookKeyCode = syncKey(client, OriginKeyBindings.freelook, "freelook", "key", freelookKeySync);

		LocalPlayer player = client.player;
		if (player == null) {
			releaseCameraMods(client);   // left the world: zoom / freelook end, sensitivity comes back
			return;
		}

		if (!jeiNoticeShown && client.gui.screen() == null) {
			jeiNoticeShown = true;
			if (com.origin.client.client.mods.StepAside.replaced("jei") == null
					&& !Mods.on("jei") && !Mods.metaBool("jeiHintShown", false)) {
				Mods.setMetaBool("jeiHintShown", true);
				player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
						"§7Origin includes §fJEI§7 (item & recipe viewer) — enable it in the"
								+ " Origin menu: §fRight Shift → Mods → JEI§7."));
			}
		}

		// Scoreboard hide toggle keybind (+ optional action-bar message)
		boolean sbDown = client.gui.screen() == null && isRawKeyDown(Mods.keyCode("scoreboard", "toggleKey"));
		if (tapped(client, Mods.keyCode("scoreboard", "toggleKey")) || (sbDown && !scoreboardKeyWasDown)) {
			// The hide is only honoured with the Scoreboard mod on: with it off the key used to say
			// "Scoreboard hidden" and change nothing. Now it switches the mod on and hides (like Full Bright).
			boolean hidden = !Mods.on("scoreboard") || !Mods.bool("scoreboard", "hideScoreboard");
			if (hidden && !Mods.on("scoreboard")) {
				Mods.setOn("scoreboard", true);
			}
			Mods.set("scoreboard", "hideScoreboard", hidden);
			if (Mods.bool("scoreboard", "displayToggleMessage")) {
				player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(
						hidden ? "Scoreboard hidden" : "Scoreboard shown"));
			}
		}
		scoreboardKeyWasDown = sbDown;

		// Full Bright toggle keybind flips the mod's own sub-toggle
		boolean fbDown = client.gui.screen() == null && isRawKeyDown(Mods.keyCode("fullbright", "key"));
		if (tapped(client, Mods.keyCode("fullbright", "key")) || (fbDown && !fullbrightKeyWasDown)) {
			// With the Lighting mod off the key used to flip a hidden setting and nothing
			// changed on screen: now it switches Lighting on with Full Bright.
			boolean on = !Mods.on("fullbright") || !Mods.bool("fullbright", "fullBright");
			if (on && !Mods.on("fullbright")) {
				Mods.setOn("fullbright", true);
			}
			Mods.set("fullbright", "fullBright", on);
			player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(on ? "Full Bright on" : "Full Bright off"));
		}
		fullbrightKeyWasDown = fbDown;

		// Nametag toggle keybinds (default unbound). Toggle All hides every
		// nametag; Toggle Players hides only other players'.
		boolean naDown = client.gui.screen() == null && isRawKeyDown(Mods.keyCode("nametags", "toggleAll"));
		if (tapped(client, Mods.keyCode("nametags", "toggleAll")) || (naDown && !nametagAllKeyWasDown)) {
			// only honoured with the Nametags mod on: with it off, switch it on and hide (like Full Bright)
			nametagsHidden = !Mods.on("nametags") || !nametagsHidden;
			if (nametagsHidden && !Mods.on("nametags")) {
				Mods.setOn("nametags", true);
			}
			if (Mods.bool("nametags", "displayToggleMessage")) {
				player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(
						nametagsHidden ? "Nametags hidden" : "Nametags shown"));
			}
		}
		nametagAllKeyWasDown = naDown;

		boolean npDown = client.gui.screen() == null && isRawKeyDown(Mods.keyCode("nametags", "togglePlayers"));
		if (tapped(client, Mods.keyCode("nametags", "togglePlayers")) || (npDown && !nametagPlayerKeyWasDown)) {
			playerNametagsHidden = !Mods.on("nametags") || !playerNametagsHidden;
			if (playerNametagsHidden && !Mods.on("nametags")) {
				Mods.setOn("nametags", true);
			}
			if (Mods.bool("nametags", "displayToggleMessage")) {
				player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(
						playerNametagsHidden ? "Player nametags hidden" : "Player nametags shown"));
			}
		}
		nametagPlayerKeyWasDown = npDown;

		// Tab list — Origin drives visibility itself so it shows even on a solo local
		// server (vanilla refuses to). Holding the Player List key always shows it;
		// the Tab Editor mod adds sticky tap-to-lock + two-way keybind sync on top.
		// Both sides in Origin's key format (util/KeyCodes). A mouse-bound Player List is
		// read through its Controls entry, like sneakKeyDown: glfwGetKey only knows
		// keyboard keys, so holding a mouse-bound Player List used to show nothing.
		int mcTab = bindCode(net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
				.getBoundKeyOf(client.options.keyPlayerList));
		boolean rawTab = client.gui.screen() == null && (KeyCodes.isMouse(mcTab)
				? client.options.keyPlayerList.isDown() : isRawKeyDown(mcTab));
		if (Mods.on("tablist")) {
			int ourTab = Mods.keyCode("tablist", "tabKey");
			if (!tabSyncInit) {
				// On first tick, adopt Minecraft's Player List binding as the source
				// of truth so the two always start in agreement.
				tabSyncInit = true;
				if (ourTab != mcTab) {
					Mods.set("tablist", "tabKey", mcTab);
					ourTab = Mods.keyCode("tablist", "tabKey");
				}
			} else if (ourTab != lastOurTabKey && ourTab != mcTab) {
				// Rebound in the Origin menu → push to Minecraft's controls.
				client.options.keyPlayerList.setKey(bindKey(ourTab));
				net.minecraft.client.KeyMapping.resetMapping();
				client.options.save();
				mcTab = ourTab;
			} else if (mcTab != lastMcTabKey && mcTab != ourTab) {
				// Rebound in Minecraft's controls → pull into the Origin option.
				Mods.set("tablist", "tabKey", mcTab);
				ourTab = Mods.keyCode("tablist", "tabKey");
			}
			lastOurTabKey = ourTab;
			lastMcTabKey = mcTab;

			long now = System.currentTimeMillis();
			if (rawTab && !tabKeyWasDown) {
				tabPressAt = now;
			}
			if (!rawTab && tabKeyWasDown) {
				// Quick tap → toggle the sticky lock; a longer hold-then-release just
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
		// Held → always visible (even solo / mod off); sticky lock only with the mod on.
		tabListVisible = rawTab || OriginDevWorld.showTabList || (Mods.on("tablist") && tabStickyOn);

		// Toggle Zoom: in toggle mode the key latches instead of holding. The
		// FOV easing itself lives in GameRendererMixin (frame-side); here we only
		// resolve whether zoom is engaged and expose it as zoomActive.
		boolean zDown = client.gui.screen() == null
				&& (isRawKeyDown(zoomKeyCode) || OriginKeyBindings.zoom.isDown());
		boolean zTap = tapped(client, zoomKeyCode);
		if (Mods.on("zoom") && Mods.bool("zoom", "toggleZoom")) {
			if (zTap || (zDown && !zoomKeyWasDown)) {
				zoomToggled = !zoomToggled;
			}
		} else {
			zoomToggled = false;
		}
		zoomKeyWasDown = zDown;
		zoomActive = Mods.on("zoom") && (Mods.bool("zoom", "toggleZoom") ? zoomToggled : zDown);
		// zoomScrollFactor (scroll-zoom depth) is reset by GameRendererMixin once the
		// zoom-out ease has finished. Resetting it here, on the release tick, made the FOV
		// jump while the smooth zoom-out was still using it.

		// Zoomed Sensitivity: temporarily scale mouse sensitivity while zoomed so
		// aiming is steadier, restoring the player's own value the instant zoom ends.
		// Not while a menu is open: Options then shows (and saves) the player's own
		// sensitivity, and a change made there is what zoom scales once it closes.
		if (zoomActive && client.gui.screen() == null) {
			if (!zoomSensApplied) {
				savedSensitivity = client.options.sensitivity().get();
				zoomSensApplied = true;
			}
			double f = Mods.num("zoom", "sensitivity");
			zoomedSensitivity = Math.max(0.0, Math.min(1.0, savedSensitivity * (f <= 0 ? 1.0 : f)));
			OptionsAutosave.originSet(client.options.sensitivity(), zoomedSensitivity);
		} else if (zoomSensApplied) {
			OptionsAutosave.originSet(client.options.sensitivity(), savedSensitivity);
			zoomSensApplied = false;
		}

		// Chunk borders toggle keybind (edge-triggered, ignored in screens).
		int cbKey = Mods.keyCode("chunkborders", "key");
		boolean cbDown = client.gui.screen() == null && isRawKeyDown(cbKey);
		if (tapped(client, cbKey) || (cbDown && !chunkKeyWasDown)) {
			Mods.setOn("chunkborders", !Mods.on("chunkborders"));
		}
		chunkKeyWasDown = cbDown;

		// Toggle Sprint / Sneak. "Hold" mode = vanilla behavior (we do
		// nothing); "Toggle" flips on the vanilla key or the custom bind.
		// Toggle Sneak/Sprint is one mod now (spec §5): the "sprint"/"sneak"
		// sub-toggles pick which the hands-free behavior applies to.
		// Toggle Sprint flips on the mod's own Sprint key; Toggle Sneak flips on
		// the player's Sneak key (Controls' "Sneak"). They used to share the
		// Sprint key, so one press started a sprint AND a crouch, and the crouch
		// ended the sprint. Neither key is consumed, so double-tap-W sprinting
		// keeps working. We also never force the
		// state OFF: while sprint is toggled the vanilla sprint key simply reads as
		// held (SprintKeyMixin) so the game drives the sprint itself; the Sneak key reads as held the
		// same way while sneak is toggled -- vanilla stays in control the rest of
		// the time.
		boolean toggleMod = Mods.on("togglesprint");
		// Mode: "Toggle" = press once, stays on. "Hold" = active only while the
		// mod's key is held (a hands-free key that isn't the vanilla one). The
		// dropdown used to be read by nothing, so Hold behaved as Toggle.
		boolean holdMode = Mods.mode("togglesprint", "mode").equals("Hold");
		// Spend both keys' taps every tick, toggle on or off: a Ctrl/Shift press made while a
		// toggle is off must not flip sprint/sneak on by itself when the toggle is turned on.
		boolean sprintTap = tapped(client, Mods.keyCode("togglesprint", "key"));
		boolean sneakTap = tapped(client, sneakKeyboardKey(client));
		if (toggleMod && Mods.bool("togglesprint", "sprint")) {
			// Read the key every tick, screens included: closing one with the key still held
			// must not count as a new press (Shift-click in the inventory, then E).
			boolean raw = isRawKeyDown(Mods.keyCode("togglesprint", "key"));
			boolean custom = client.gui.screen() == null && raw;
			boolean edge = sprintTap || (custom && !sprintKeyWasDown);
			sprintKeyWasDown = raw;
			if (holdMode) {
				FEATURES.sprintToggledOn = custom;
			} else if (edge) {
				FEATURES.sprintToggledOn = !FEATURES.sprintToggledOn;
			}
			// The sprint itself is NOT forced from here any more. While the
			// toggle is on, SprintKeyMixin makes the vanilla sprint key read as
			// held, so the game starts (and re-starts) the sprint on its own at
			// the right point in the tick -- see keyHeldByToggle().
		} else {
			FEATURES.sprintToggledOn = false;
		}

		if (toggleMod && Mods.bool("togglesprint", "sneak")) {
			// Read the key every tick, screens included: closing one with the key still held
			// must not count as a new press (Shift-click in the inventory, then E).
			boolean raw = sneakKeyDown(client);
			boolean custom = client.gui.screen() == null && raw;
			boolean edge = sneakTap || (custom && !sneakKeyWasDown);
			sneakKeyWasDown = raw;
			if (holdMode) {
				FEATURES.sneakToggledOn = custom;
			} else if (edge) {
				FEATURES.sneakToggledOn = !FEATURES.sneakToggledOn;
			}
			// The crouch is NOT forced from here: while the toggle is on, SprintKeyMixin
			// makes the vanilla Sneak key read as held, so the game's own input sneaks
			// and the server sees it -- see keyHeldByToggle().
		} else {
			FEATURES.sneakToggledOn = false;
		}

		// Fly Boost: multiply flight speed, but ONLY in creative and only while
		// airborne -- it never touches survival movement, so it's a QoL tweak, not a
		// speed hack. It scales the speed in effect (vanilla's, or a server's /flyspeed)
		// and restores exactly that afterwards, never a hard-coded default. Spectator is
		// left alone: there the mouse wheel sets the flight speed, and a per-tick boost
		// overwrote every scroll.
		var abilities = player.getAbilities();
		if (Mods.on("togglesprint") && Mods.bool("togglesprint", "flyBoost")
				&& abilities.flying && player.isCreative()) {
			float now = abilities.getFlyingSpeed();
			if (!flyBoostApplied || Math.abs(now - flyBoostSet) > 1.0e-6f) {
				flyBoostBase = now;   // first boosted tick, or the speed was changed by someone else
			}
			float mult = (float) Math.max(1.0, Mods.num("togglesprint", "flyBoostAmount"));
			flyBoostSet = flyBoostBase * mult;
			abilities.setFlyingSpeed(flyBoostSet);
			flyBoostApplied = true;
		} else if (flyBoostApplied) {
			if (Math.abs(abilities.getFlyingSpeed() - flyBoostSet) <= 1.0e-6f) {
				abilities.setFlyingSpeed(flyBoostBase);   // still ours: put the player's speed back
			}
			flyBoostApplied = false;
		}

		// Freelook: one key (default Left Alt), the Origin menu's and Controls'
		// kept equal by syncKey. Hold = look around; release = snap back (the
		// player's real rotation is never touched — see MouseHandlerMixin).
		// "Toggle Freelook" turns the hold into a press-on/press-off latch.
		boolean keyDown = Mods.on("freelook") && client.gui.screen() == null
				&& ((Mods.bool("freelook", "toggle") ? keyDownOrTapped(freelookKeyCode) : isRawKeyDown(freelookKeyCode)) || OriginKeyBindings.freelook.isDown());
		boolean freelookDown = Mods.bool("freelook", "toggle")
				? (keyDown && !freelookWasDown) != OriginFreelookState.active
				: keyDown;
		if (!Mods.on("freelook")) {
			// mod off, or stepped aside for the player's own mod: a toggled-on Freelook ends
			// and the camera comes back (it used to stay detached with no way out)
			freelookDown = false;
		}
		// Hypixel bans freelook: there the key does nothing (an action-bar line on each
		// press says why) and a toggled-on freelook from before the join ends at once.
		// Gated here, where the camera detach starts, so every camera hook stays inert.
		if ((freelookDown || OriginFreelookState.active)
				&& com.origin.client.client.mods.Hypixel.bansFreelook(client)) {
			if ((keyDown && !freelookWasDown) || OriginFreelookState.active) {
				com.origin.client.client.mods.Hypixel.sayFreelookOff(client);
			}
			freelookDown = false;
		}
		if (freelookDown && !OriginFreelookState.active) {
			OriginFreelookState.cameraYaw = player.getViewYRot(1f);
			OriginFreelookState.cameraPitch = player.getViewXRot(1f);
			OriginFreelookState.active = true;
			// Third Person mode = Lunar-style orbit: jump to third person for
			// the hold and restore whatever perspective the player was in.
			if (Mods.mode("freelook", "listMode").equals("Third Person")) {
				// Snaplook engaged: Freelook takes over the view Snaplook would restore, so the
				// one released last puts back the view from before the first one started
				net.minecraft.client.CameraType before = com.origin.client.client.mods.Snaplook.handOver();
				savedPerspective = before != null ? before : client.options.getCameraType();
				client.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
			}
		} else if (!freelookDown && OriginFreelookState.active) {
			endFreelook(client);
		}
		freelookWasDown = keyDown;

		// Smooth Camera Movement (zoom / freelook / snaplook): ride vanilla's cinematic
		// camera smoothing while either is engaged, then restore the player's own
		// setting the moment both release.
		boolean wantSmooth = (zoomActive && Mods.bool("zoom", "smoothCamera"))
				|| (OriginFreelookState.active && Mods.on("freelook") && Mods.bool("freelook", "smoothCamera"))
				|| com.origin.client.client.mods.Snaplook.wantsSmoothCamera();
		if (wantSmooth && !smoothCamApplied) {
			savedSmoothCam = client.options.smoothCamera;
			client.options.smoothCamera = true;
			smoothCamApplied = true;
		} else if (!wantSmooth && smoothCamApplied) {
			client.options.smoothCamera = savedSmoothCam;
			smoothCamApplied = false;
		}
		// Zoom's sensitivity and smooth camera are not the player's settings:
		// options.txt waits until they are put back.
		OptionsAutosave.held = zoomSensApplied || smoothCamApplied;
	}

	/** Ends Freelook and puts back the view it changed (Third Person mode). If Snaplook is
	 *  still engaged (toggle mode) it keeps its front view and restores this one later. */
	private void endFreelook(Minecraft client) {
		OriginFreelookState.active = false;
		if (savedPerspective != null) {
			if (!com.origin.client.client.mods.Snaplook.takeBack(client, savedPerspective)) {
				client.options.setCameraType(savedPerspective);
			}
			savedPerspective = null;
		}
	}

	// Leaving a world: the tick returns early without a player, so Toggle Zoom / Toggle
	// Freelook used to survive into the next world and Zoom's lowered sensitivity stayed
	// on the title screen. Only flag checks, so running it on every no-player tick is free.
	private void releaseCameraMods(Minecraft client) {
		zoomToggled = false;
		zoomActive = false;
		zoomScrollFactor = 1.0;
		if (zoomSensApplied) {
			OptionsAutosave.originSet(client.options.sensitivity(), savedSensitivity);
			zoomSensApplied = false;
		}
		if (OriginFreelookState.active) {
			endFreelook(client);
		}
		if (smoothCamApplied) {
			client.options.smoothCamera = savedSmoothCam;
			smoothCamApplied = false;
		}
		OptionsAutosave.held = zoomSensApplied || smoothCamApplied;
	}

	// Weather Changer: forces client-side rain/thunder levels per the mode.
	// Snow mode renders as snowfall in cold biomes (that's how MC does snow);
	// Clear additionally skips the precipitation render pass entirely
	// (LevelRendererMixin). Server weather/gameplay is never touched.
	private void applyWeather(Minecraft client) {
		if (!Mods.on("weather") || client.level == null) {
			return;
		}
		// NOTE: no setRainLevel/setThunderLevel here any more — the values are now
		// produced on READ by LevelWeatherMixin -> WeatherOverride (instant switch,
		// nothing left behind, server weather untouched).
		String mode = Mods.mode("weather", "mode");
		boolean thunder = com.origin.client.client.mods.WeatherOverride.thunderOn(mode);

		// Play Thunder Sounds: forcing the thunder level alone never actually
		// makes a sound (vanilla thunder rides real lightning bolts we don't
		// spawn), so play a rolling thunder clip on a gentle cadence instead.
		if (thunder && Mods.bool("weather", "playThunderSounds") && client.player != null) {
			if (++thunderSoundTicks >= 300) {   // ~every 15 seconds
				thunderSoundTicks = 0;
				client.level.playLocalSound(client.player.getX(), client.player.getY(), client.player.getZ(),
						net.minecraft.sounds.SoundEvents.LIGHTNING_BOLT_THUNDER,
						net.minecraft.sounds.SoundSource.WEATHER, 1.0f, 0.9f, false);
			}
		} else {
			thunderSoundTicks = 0;
		}
	}

	// Time Changer: slider (live), Use Real Current Time, +/- keybinds, and
	// Time Passage all resolve into one timeOverride that LevelTimeMixin reads.
	private void applyTimeChanger(Minecraft client) {
		if (!Mods.on("timechanger")) {
			return;
		}
		double base = Mods.num("timechanger", "time");
		if (Mods.bool("timechanger", "useRealTime")) {
			var now = java.time.LocalTime.now();
			// noon IRL = noon in-game: 06:00 IRL maps to tick 0 (sunrise)
			base = ((now.getHour() * 1000.0 + now.getMinute() * 1000.0 / 60.0) - 6000 + 24000) % 24000;
		}
		boolean inc = client.gui.screen() == null && keyDownOrTapped(Mods.keyCode("timechanger", "increaseKey"));
		boolean dec = client.gui.screen() == null && keyDownOrTapped(Mods.keyCode("timechanger", "decreaseKey"));
		if (((inc && !timeIncWasDown) || (dec && !timeDecWasDown)) && Mods.bool("timechanger", "useRealTime")) {
			// [ or ] with Use Real Time on did nothing (real time overwrote the step every
			// tick): switch real time off (saved), then step from the current real time.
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

	/** Once a frame (GameRendererFrameMixin): above normal speed the sky moved several minutes at once, 20
	 *  times a second, so the frames between two ticks fill in the way. */
	public static void timePassageFrame() {
		if (timeStep <= 1 || !Mods.on("timechanger")) {
			return;   // at normal speed the sky moves one tick per tick, like vanilla's
		}
		timeOverride = (timeAtTick + timeStep * Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true)) % 24000;
	}

	// Live sky while dragging the Time slider in the mod menu. applyTimeChanger
	// only runs per client tick (20x/sec), so the sky visibly stepped behind the
	// thumb; the menu calls this on every drag event instead. Same resolution as
	// applyTimeChanger minus the +/- keys. Use Real Current Time ignores the
	// slider there, so it ignores it here too (else the sky would flicker
	// between the two every tick). Client-side only, like the rest of it.
	public static void previewTimeSlider(double time) {
		if (Mods.bool("timechanger", "useRealTime")) {
			return;
		}
		timeAtTick = (time + timePassageAccum) % 24000;
		timeOverride = timeAtTick;
	}

	// Chat options ride the vanilla accessibility options. IMPORTANT mapping:
	// "Background Opacity" drives textBackgroundOpacity — the grey box behind
	// chat lines — NOT chatOpacity (which fades the TEXT itself; wiring the
	// slider there made messages unreadable). chatOpacity (Chat Text Opacity) is
	// the player's alone: the card has no control for it, so it is never touched.
	// These are Origin's values, never the player's: both of the player's
	// own values come back when the mod turns off, and every options.txt write
	// swaps them in for the write (OptionsAutosave.Swap, registered in
	// onInitializeClient), so the file never stores the Chat mod's values.
	private void applyChat(Minecraft client) {
		boolean on = Mods.on("chat");
		if (on) {
			if (!chatApplied) {
				savedChatOpacity = client.options.textBackgroundOpacity().get();
				savedChatScale = client.options.chatScale().get();
				chatApplied = true;
			} else {
				adoptVanillaChat(client.options);
			}
			putChatValues(client.options);
		} else if (chatApplied) {
			putPlayerChatValues(client.options);
			chatApplied = false;
			putChatOpacity = putChatScale = -1;
		}
	}

	// One setting, two places (MEDIA-2): moving Minecraft's own Chat Settings slider for the
	// background opacity or the chat scale while the Chat card is on sets the card's value
	// (and the player's own, so options.txt and turning the card off keep it) instead of
	// snapping back on the next tick. The card's Scale stops at 50%, so a smaller vanilla
	// scale shows as 50% while the card is on and comes back when it is turned off.
	private void adoptVanillaChat(net.minecraft.client.Options options) {
		double bg = options.textBackgroundOpacity().get();
		if (putChatOpacity >= 0 && Math.abs(bg - putChatOpacity) > 1e-6) {
			Mods.set("chat", "opacity", bg);
			savedChatOpacity = bg;
			putChatOpacity = bg;
		}
		double scale = options.chatScale().get();
		if (putChatScale >= 0 && Math.abs(scale - putChatScale) > 1e-6) {
			Mods.set("chat", "scale", Math.max(0.5, Math.min(1.0, scale)));
			savedChatScale = scale;
			putChatScale = scale;
		}
	}

	// Zoom's lowered sensitivity and the smooth camera are Origin's values, never the
	// player's: every options.txt write (vanilla's screens, F11, the key sync, the
	// autosave) gets the player's own for the length of the write, so a crash or a
	// killed game mid-zoom can't leave them in options.txt for Settings Sync to spread.
	private void cameraOptionsForSave(net.minecraft.client.Options options, boolean playerValues) {
		if (zoomSensApplied) {
			options.sensitivity().set(playerValues ? savedSensitivity : zoomedSensitivity);
		}
		if (smoothCamApplied) {
			options.smoothCamera = playerValues ? savedSmoothCam : true;
		}
	}

	private void putChatValues(net.minecraft.client.Options options) {
		options.textBackgroundOpacity().set(Mods.num("chat", "opacity"));
		options.chatScale().set(Mods.num("chat", "scale"));
		putChatOpacity = options.textBackgroundOpacity().get();
		putChatScale = options.chatScale().get();
	}

	private void putPlayerChatValues(net.minecraft.client.Options options) {
		options.textBackgroundOpacity().set(savedChatOpacity);
		options.chatScale().set(savedChatScale);
	}

	// One key per action (Zoom, Freelook). The Origin menu's key option and the
	// Controls entry are ONE binding, kept equal both ways like the Tab key:
	// whichever side the player rebinds is copied to the other, so only one key
	// ever fires the action (two separate keys used to: rebinding one left the
	// other, C or Left Alt, still zooming / freelooking). On the first sync the
	// Origin menu's key wins when it is set (it is what always fired), except over
	// a mouse button in Controls (a mouse bind is only ever made there). Both sides
	// are compared in Origin's key format (util/KeyCodes): a mouse button is stored
	// as a mouse code, so it reaches every version through Settings Sync, and it
	// fires through the Controls entry's isDown().
	private static final class KeySync {
		int ours = Integer.MIN_VALUE;   // the Origin menu's key at the last sync
		String controls;                // the Controls entry's key name at the last sync; null = never synced
	}

	private static final KeySync zoomKeySync = new KeySync(), freelookKeySync = new KeySync();
	private static int zoomKeyCode = -1, freelookKeyCode = -1;

	/** Syncs one Origin-menu key with its Controls entry; returns Origin's key (util/KeyCodes format). */
	private static int syncKey(Minecraft client, net.minecraft.client.KeyMapping mapping, String modId, String opt, KeySync s) {
		int ours = Mods.keyCode(modId, opt);
		try {
			InputConstants.Key bound = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(mapping);
			int controls = bindCode(bound);
			boolean push = false;
			if (s.controls == null) {
				if (ours != KeyCodes.UNBOUND && ours != controls && !KeyCodes.isMouse(controls)) {
					push = true;
				} else if (ours != controls && controls != KeyCodes.UNBOUND) {
					Mods.set(modId, opt, controls);
					ours = Mods.keyCode(modId, opt);   // as stored: a key the file can't hold reads None
				}
			} else if (ours != s.ours) {
				push = ours != controls;            // rebound in the Origin menu
			} else if (!bound.getName().equals(s.controls) && ours != controls) {
				Mods.set(modId, opt, controls);     // rebound in Controls
				ours = Mods.keyCode(modId, opt);
			}
			if (push) {
				mapping.setKey(bindKey(ours));
				net.minecraft.client.KeyMapping.resetMapping();
				client.options.save();
			}
			s.ours = ours;
			s.controls = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(mapping).getName();
		} catch (Throwable t) {
			// fail-soft: the Origin menu's key still works on its own
		}
		return ours;
	}

	/** A Controls binding in Origin's key format (util/KeyCodes): its keyboard key, its
	 *  mouse button, or UNBOUND. 26.3: a mouse button goes by its options.txt name
	 *  (key.mouse.left / key.mouse.4 ...), the form every version agrees on, so the
	 *  button stays right whatever numbering SDL3 gives it. */
	private static int bindCode(InputConstants.Key key) {
		if (key.getType() == InputConstants.Type.MOUSE) {
			return KeyCodes.mouseFromName(key.getName());
		}
		return key.getType() == InputConstants.Type.KEYBOARD && key.getValue() > 0 ? key.getValue() : KeyCodes.UNBOUND;
	}

	/** The Controls binding for an Origin key code. Unbound is InputConstants.UNKNOWN
	 *  itself: on 26.3 UNKNOWN is key 0, so getOrCreate(-1) made a phantom key that
	 *  Controls showed as bound and options.txt saved as key.keyboard.-1. */
	private static InputConstants.Key bindKey(int code) {
		if (KeyCodes.isMouse(code)) {
			try {
				return InputConstants.getKey(KeyCodes.mouseName(code));
			} catch (RuntimeException e) {
				return InputConstants.UNKNOWN;
			}
		}
		return code > 0 ? InputConstants.Type.KEYBOARD.getOrCreate(code) : InputConstants.UNKNOWN;
	}

	/** The player's Sneak key as a GLFW keyboard key, or -1 when it is a mouse button
	 *  (a mouse bind is read through its KeyMapping in sneakKeyDown instead). */
	private static int sneakKeyboardKey(Minecraft client) {
		try {
			InputConstants.Key bound = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(client.options.keyShift);
			return bound.getType() == InputConstants.Type.KEYBOARD ? bound.getValue() : -1;
		} catch (Throwable t) {
			return -1;
		}
	}

	/** Physical state of the player's Sneak key (Controls' "Sneak"), read raw so
	 *  vanilla's own Sneak: Toggle option and key clashes can't hide a press. */
	private static boolean sneakKeyDown(Minecraft client) {
		try {
			InputConstants.Key bound = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(client.options.keyShift);
			if (bound.getType() == InputConstants.Type.MOUSE) {
				readingRealSneakKey = true;   // the player's own press, not the toggle's "held"
				try {
					return client.options.keyShift.isDown();
				} finally {
					readingRealSneakKey = false;
				}
			}
			return isRawKeyDown(bound.getValue());
		} catch (Throwable t) {
			return false;
		}
	}

	private void applyHitboxes(Minecraft client) {
		boolean on = Mods.on("hitboxes");
		if (on != hitboxesApplied) {
			// 1.21.11: the hitbox flag moved into the debug-entries system.
			var entries = client.debugEntries;
			var id = net.minecraft.client.gui.components.debug.DebugScreenEntries.ENTITY_HITBOXES;
			if (entries.isCurrentlyEnabled(id) != on) {
				entries.toggleStatus(id);
			}
			hitboxesApplied = on;
		}
	}

	// A player's own JEI jar: Origin steps aside for it (StepAsideDetect: its toggle
	// mixins stop hiding it). A different version is still worth a log line: the toggle
	// mixins target the bundled JEI's internals, so forcing Origin's switch back on may not bind.
	private static void detectForeignJei() {
		net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("jei").ifPresent(c -> {
			String v = c.getMetadata().getVersion().getFriendlyString();
			if (!BUNDLED_JEI.equals(v)) {
				com.origin.client.OriginClient.LOGGER.warn(
						"Origin bundles JEI {} but JEI {} is loaded -- a separate JEI jar is overriding "
								+ "the bundled one; JEI integration may not work until it is removed.", BUNDLED_JEI, v);
			}
		});
	}
}
