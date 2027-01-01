package com.origin.client.client;

import com.origin.client.client.mods.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EnumPlayerModelParts;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

/**
 * DEV-ONLY in-world captures for dev-shots.yml (ORIGIN_SHOTS_SET=world): the
 * design set never enters a world, so world-render bugs (Color Saturation's
 * black world / white vignette, 2026-10-12) were invisible to it. This creates
 * a fresh world, waits for it to draw, then captures it with Color Saturation
 * off and on, then the in-world features (DevFeatureShots: every HUD readout,
 * Hitbox, Rain and Snow, Nametags in F5), then your player in third person wearing head, face and back
 * items from every side (with and without the skin's outer layer: the
 * cosmetics fit over it), the pause menu, the Cosmetics window and a demo party
 * (Party HUD, markers, a ping), and quits. Same shots and file names as 1.21.1.
 *
 * 1.8.9: the world is created straight through Minecraft.launchIntegratedServer
 * (what GuiCreateWorld's button does) instead of pressing the Create buttons by
 * their labels -- one call, no dependence on how the menus area restyles those
 * screens. Window resize / capture: OriginDevShots' LWJGL 2 helpers. Screens of
 * other areas (Cosmetics, the social demo) by class name, so a missing area
 * skips its shot instead of failing the run.
 */
final class OriginDevWorld {
	private OriginDevWorld() {
	}

	private static int phase = 0;
	private static long nextAt = 0;
	private static long loadedAt = 0;

	static void tick(Minecraft mc, String dir) {
		long now = System.currentTimeMillis();
		if (now < nextAt) {
			return;
		}
		nextAt = now + 1000;
		try {
			if (phase == 0) {
				// Title is up (OriginDevShots waited for it): make a fresh world.
				OriginDevShots.resizeWindow(mc, 1920, 1080);
				// 1.8.9 re-opens the pause menu EVERY tick the window lacks focus (always,
				// under Xvfb), so closing it below can't win -- switch the behaviour off
				// for this dev run (the harness only runs with ORIGIN_SHOTS set).
				mc.gameSettings.pauseOnLostFocus = false;
				String folder = "OriginDevWorld-" + now;
				WorldSettings settings = new WorldSettings(1234567L, WorldSettings.GameType.CREATIVE,
						true, false, WorldType.DEFAULT);
				log("[dev-shots] creating world " + folder);
				phase = 1;
				mc.launchIntegratedServer(folder, "Origin Dev World", settings);
				return;
			}
			if (phase == 1) {
				if (mc.theWorld == null) {
					return;
				}
				if (mc.currentScreen instanceof GuiIngameMenu) {
					mc.displayGuiScreen(null);   // lost focus under Xvfb
				}
				if (mc.thePlayer == null || mc.currentScreen != null) {
					return;
				}
				if (loadedAt == 0) {
					loadedAt = now;
					// The feature shots' stage goes up now, so its chunks re-mesh during the 20 s spawn wait and
					// the shots before them (26.3 under CI's software GL took ~30 s to redraw a stage built later).
					featureScene(mc);
					return;
				}
				if (now - loadedAt < 20000) {
					return;   // let the chunks around spawn build and draw
				}
				OriginDevShots.grab(mc, dir, "world_off_1920x1080.png");
				Mods.setOn("colorsaturation", true);
				Mods.set("colorsaturation", "saturation", 1.8);
				phase = 2;
				nextAt = now + 2500;
				return;
			}
			if (phase == 2) {
				if (mc.currentScreen instanceof GuiIngameMenu) {
					mc.displayGuiScreen(null);
				}
				OriginDevShots.grab(mc, dir, "world_sat_1920x1080.png");
				Mods.set("colorsaturation", "saturation", 1.0);
				Mods.set("colorsaturation", "brightness", 1.4);
				phase = 3;
				nextAt = now + 2500;
				return;
			}
			if (phase == 3) {
				OriginDevShots.grab(mc, dir, "world_bright_1920x1080.png");
				Mods.setOn("colorsaturation", false);
				// The Origin features that only show in a world (DevFeatureShots), then the fit shots.
				phase = 20;
				return;
			}
			if (phase == 20) {
				if (featureStep(mc, dir)) {
					return;
				}
				phase = 30;
				return;
			}
			if (phase == 30) {
				if (fitStep(mc, dir)) {
					return;
				}
				// The pause menu (its Cosmetics button sits among vanilla's buttons).
				mc.displayGuiScreen(new GuiIngameMenu());
				phase = 4;
				nextAt = now + 1500;
				return;
			}
			if (phase == 4) {
				OriginDevShots.grab(mc, dir, "pause_1920x1080.png");
				phase = 41;   // Esc on "Leave this world?" next; a failure there only costs its log line
				nextAt = now + 1500;
				log("[dev-shots] leave prompt: disconnect click opened " + name(clickDisconnect(mc)));
				return;
			}
			if (phase == 41) {
				OriginDevShots.grab(mc, dir, "leave_prompt_1920x1080.png");
				phase = 42;
				nextAt = now + 1000;
				queueEsc();
				return;
			}
			if (phase == 42) {
				log("[dev-shots] leave prompt: Esc went to " + name(mc.currentScreen) + " (want GuiIngameMenu)");
				// The player's inventory on default settings: no blur behind it (Will, 2026-10-27).
				mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiInventory(mc.thePlayer));
				phase = 40;
				nextAt = now + 1500;
				return;
			}
			if (phase == 40) {
				OriginDevShots.grab(mc, dir, "inventory_1920x1080.png");
				// The Cosmetics window over the world: its preview is the real player here.
				net.minecraft.client.gui.GuiScreen cos =
						OriginDevShots.make("com.origin.client.client.gui.CosmeticsScreen", (Object) null);
				mc.displayGuiScreen(cos);
				phase = cos == null ? 6 : 5;
				nextAt = now + 2500;
				if (cos == null) {
					log("[dev-shots] cosmetics_world skipped: CosmeticsScreen is not available");
					mc.displayGuiScreen(null);
					OriginDevShots.callStatic("com.origin.client.client.social.SocialDemo", "install", true);
				}
				return;
			}
			if (phase == 5) {
				OriginDevShots.grab(mc, dir, "cosmetics_world_1920x1080.png");
				// Friends & Party: a demo party standing in front of the camera, with a ping
				mc.displayGuiScreen(null);
				OriginDevShots.callStatic("com.origin.client.client.social.SocialDemo", "install", true);
				phase = 6;
				nextAt = now + 2500;
				return;
			}
			if (phase == 6) {
				if (mc.currentScreen instanceof GuiIngameMenu) {
					mc.displayGuiScreen(null);
				}
				OriginDevShots.grab(mc, dir, "party_world_1920x1080.png");
				com.origin.client.OriginClient.LOGGER.info("[dev-shots] done — world set in {}", dir);
				phase = 7;
				mc.shutdown();
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("[dev-shots] world step {} failed", phase, t);
			phase = 7;
			mc.shutdown();
		}
	}

	// ---- Origin features in a real world (DevFeatureShots: HUD readouts, Hitbox, Weather, Nametags) ----
	// 1.8.9: the same steps as 1.21.1's featureStep; rotationYaw / rotationPitch and thirdPersonView
	// (0 = first person, 1 = behind) stand in for getYRot / setXRot and CameraType, and the commands run
	// through the server's own command manager on its thread, as OriginDevPanorama does.
	private static int featIdx = -1;

	/**
	 * Builds the feature shots' stage and scene (DevFeatureShots.sceneCommands) around the player.
	 * 1.8.9: nametags_f5 shows only YOUR tag, not Bessie's or Origin Tester's, and that is vanilla 1.8.9,
	 * not Origin. RenderLiving.canRenderName asks entity.getAlwaysRenderNameTagForRender(), which
	 * EntityLivingBase hard-codes to false (EntityLiving doesn't override it; 1.9 fixed it), so a named
	 * mob's tag shows only while it is under the crosshair within reach. CustomNameVisible:1b is read and
	 * synced (dev-shots probe 2026-11-03: client dw3=1, getAlwaysRenderNameTag=true, canRenderName=false).
	 */
	private static void featureScene(Minecraft mc) {
		featServer(mc, DevFeatureShots.sceneCommands(mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
				mc.thePlayer.rotationYaw, DevFeatureShots.Dialect.LEGACY_189));
	}

	/** One step of the feature shots (per shot: switch on + wait, grab); false once all are taken. */
	private static boolean featureStep(Minecraft mc, String dir) {
		if (mc.currentScreen instanceof GuiIngameMenu) {
			mc.displayGuiScreen(null);
		}
		DevFeatureShots.Shot[] shots = DevFeatureShots.Shot.values();
		if (featIdx == -1) {
			mc.thePlayer.rotationPitch = 10f;   // a little down: the mobs 6 blocks ahead sit mid-frame, sky still in view
		} else {
			OriginDevShots.grab(mc, dir, shots[featIdx].file);
		}
		featIdx++;
		if (featIdx >= shots.length) {
			DevFeatureShots.restore();
			mc.gameSettings.thirdPersonView = 0;
			mc.thePlayer.rotationPitch = 0f;
			featServer(mc, DevFeatureShots.cleanupCommands(DevFeatureShots.Dialect.LEGACY_189));
			log("[dev-shots] feature shots done");
			return false;
		}
		DevFeatureShots.Shot s = shots[featIdx];
		DevFeatureShots.apply(s);
		mc.gameSettings.thirdPersonView = s.thirdPerson ? 1 : 0;
		nextAt = System.currentTimeMillis() + s.settleMs;
		return true;
	}

	/** Runs the commands on the integrated server's thread, as the server itself (no cheats needed). */
	private static void featServer(Minecraft mc, final java.util.List<String> cmds) {
		final net.minecraft.server.integrated.IntegratedServer server = mc.getIntegratedServer();
		if (server == null) {
			return;
		}
		server.addScheduledTask(new Runnable() {
			@Override
			public void run() {
				for (String c : cmds) {
					server.getCommandManager().executeCommand(server, c);
				}
			}
		});
	}

	// ---- cosmetics on your own player, orbited by the freelook camera (toggle mode keeps it latched) ----
	private static final String[][] FIT_LOOKS = {
			{"hat-headband", "mask-shades", "pack-shell"},
			{"hat-visor", "mask-goggles", "pack-explorer"},
	};
	/** Camera yaw relative to the player (0 = behind), and the shot's name. */
	private static final Object[][] FIT_VIEWS = {{0f, "back"}, {90f, "side90"}, {-90f, "side270"}, {180f, "front"}, {35f, "back35"}};
	private static int fitStep = -1;
	private static float fitBaseYaw;

	/** One step of the fit shots (dress, then aim + wait, then grab); false once every shot is taken. */
	private static boolean fitStep(Minecraft mc, String dir) {
		int perLook = FIT_VIEWS.length;
		int total = FIT_LOOKS.length * perLook + 1;   // + the first look's side view with the outer layer hidden
		if (mc.currentScreen instanceof GuiIngameMenu) {
			mc.displayGuiScreen(null);
		}
		if (fitStep == -1) {
			// 1.8.9: rotationYaw / rotationPitch, fovSetting and thirdPersonView (1 = behind) are
			// 1.21.1's getYRot / setXRot, fov() and CameraType.THIRD_PERSON_BACK
			fitBaseYaw = mc.thePlayer.rotationYaw;
			mc.thePlayer.rotationPitch = 0f;
			mc.gameSettings.fovSetting = 30f;
			mc.gameSettings.thirdPersonView = 1;
			Mods.setOn("freelook", true);
			Mods.set("freelook", "toggle", true);
			fitStep = 0;
		} else {
			int done = fitStep - 1;   // the step aimed last tick: grab it now
			boolean wasNoLayer = done == total - 1;
			String[] look = FIT_LOOKS[wasNoLayer ? 0 : done / perLook];
			String view = wasNoLayer ? "side90-nolayer" : (String) FIT_VIEWS[done % perLook][1];
			OriginDevShots.grab(mc, dir, "fit_" + look[0] + "_" + view + "_1920x1080.png");
		}
		if (fitStep >= total) {
			com.origin.client.client.cosmetics.CosmeticsService.devWear(null);
			log("[dev-shots] fit shots done");
			OriginFreelookState.active = false;
			mc.gameSettings.setModelPartEnabled(EnumPlayerModelParts.HAT, true);
			mc.gameSettings.setModelPartEnabled(EnumPlayerModelParts.JACKET, true);
			mc.gameSettings.fovSetting = 70f;
			mc.gameSettings.thirdPersonView = 0;
			return false;
		}
		boolean noLayer = fitStep == total - 1;
		String[] look = FIT_LOOKS[noLayer ? 0 : fitStep / perLook];
		com.origin.client.client.cosmetics.CosmeticsService.devWear(
				new com.origin.client.client.cosmetics.CosmeticsService.Look(null, look[0], look[1], look[2], null));
		// 1.8.9: GameSettings.setModelPartEnabled is 1.21.1's Options.toggleModelPart (it also tells the server)
		mc.gameSettings.setModelPartEnabled(EnumPlayerModelParts.HAT, !noLayer);
		mc.gameSettings.setModelPartEnabled(EnumPlayerModelParts.JACKET, !noLayer);
		float rel = noLayer ? 90f : (Float) FIT_VIEWS[fitStep % perLook][0];
		OriginFreelookState.cameraYaw = fitBaseYaw + rel;
		OriginFreelookState.cameraPitch = 12f;
		OriginFreelookState.active = true;
		fitStep++;
		nextAt = System.currentTimeMillis() + (noLayer ? 3000 : 1500);   // the layer change goes via the server
		return true;
	}

	// ---- In-world smoke step (boot-smoke + the dev-shots design set), 1.21.1's OriginDevWorld.inWorldTick ----
	// The screen sets never enter a world, so a mod that boots to the title and then breaks the moment a
	// world loads (HUD, mod menu over a world, Save and Quit) passed every gate. This is the one in-world
	// route both gates share, turned on per module by "inworld": true in src/mods/live-modules.json:
	//   boot-smoke.yml -> smoke.py --inworld DIR -> env ORIGIN_SMOKE_WORLD=DIR (OriginClientMod.onEndTick)
	//   dev-shots.yml design set -> env ORIGIN_INWORLD=1 (OriginDevShots.finish hands over to it)
	// Steps, each with a deadline: make (or reopen) a flat test world straight through
	// Minecraft.launchIntegratedServer (what GuiCreateWorld / GuiSelectWorld do), wait until Origin's HUD has
	// really drawn (HudElements.passes climbing), shoot it, open the Mod Menu over the world, shoot it, Save
	// and Quit back to the title. One verdict line, gated by smoke.py and check_shots.py:
	//   [origin-smoke] in-world: PASS      or      [origin-smoke] in-world: FAIL <reason>
	// A throw or a missed deadline is a FAIL, never a hang. It always ends with onEnd + mc.shutdown().
	// 1.8.9: Save and Quit is GuiIngameMenu.actionPerformed's button 1 (sendQuittingDisconnectingPacket,
	// loadWorld(null), GuiMainMenu); Forge's loadWorld(null) waits in a sleep loop until the integrated
	// server reports isServerStopped (javap), so the world is saved when it returns.
	static final String SMOKE_WORLD = "origin-smoke";
	private static final long IW_LOAD_MS = 240000, IW_QUIT_MS = 90000;
	private static int iw = 0;
	private static long iwAt = 0, iwFrom = 0, iwHudFrom = -1, iwHudAt = 0;
	private static Boolean iwLimitUnfocused;
	private static Boolean iwPauseOnLostFocus;
	private static net.minecraft.world.EnumDifficulty iwDifficulty;
	private static boolean iwDone;
	// Dev tool: env ORIGIN_INWORLD_LOOPS=N (dev-shots input inworld_loops) repeats enter -> shoot -> Save and
	// Quit N times in one run, so an intermittent quit/load wedge shows up in one CI run, not one in ten.
	private static final int IW_LOOPS = loops();
	private static int iwLoop = 1;

	private static int loops() {
		try {
			String v = System.getenv("ORIGIN_INWORLD_LOOPS");
			return v == null || v.trim().isEmpty() ? 1 : Math.max(1, Integer.parseInt(v.trim()));
		} catch (NumberFormatException e) {
			return 1;
		}
	}

	private static boolean iwBench;   // OriginScreenBench (dev-shots set=screens) is driving the world

	static void inWorldTick(Minecraft mc, String dir, Runnable onEnd) {
		if (iwDone) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now < iwAt) {
			return;
		}
		try {
			switch (iw) {
				case 0: {
					boolean exists = mc.getSaveLoader().canLoadWorld(SMOKE_WORLD);
					log("[origin-smoke] in-world: starting (" + (exists ? "reopening" : "creating")
							+ " flat world '" + SMOKE_WORLD + "')");
					// Xvfb has no window manager, so the window is never focused: with Limit Unfocused FPS on,
					// Origin's HUD skips itself (FrameWatch.idle), and 1.8.9 re-opens the pause menu every tick
					// the window lacks focus. Both off for the step, restored at the end. Peaceful: a flat world's
					// slime chunks would otherwise spawn slimes onto the player (y 4 is under slime height).
					if (iwLimitUnfocused == null) iwLimitUnfocused = Mods.bool(Mods.PERFORMANCE_ID, "limitUnfocusedFps");
					Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);
					if (iwPauseOnLostFocus == null) iwPauseOnLostFocus = mc.gameSettings.pauseOnLostFocus;
					mc.gameSettings.pauseOnLostFocus = false;
					if (iwDifficulty == null) iwDifficulty = mc.gameSettings.difficulty;   // first loop's value
					mc.gameSettings.difficulty = net.minecraft.world.EnumDifficulty.PEACEFUL;
					if (mc.displayWidth < 1280) {
						OriginDevShots.resizeWindow(mc, 1280, 720);   // boot-smoke's 854x480 default is too small to read
					}
					iw = 1;
					iwFrom = now;
					if (exists) {
						mc.launchIntegratedServer(SMOKE_WORLD, SMOKE_WORLD, null);
					} else {
						WorldSettings settings = new WorldSettings(20261027L, WorldSettings.GameType.SURVIVAL,
								false, false, WorldType.FLAT);
						mc.launchIntegratedServer(SMOKE_WORLD, "Origin Smoke", settings);
					}
					// A reopened world keeps the difficulty saved in its level.dat, not gameSettings' (a reopen in
					// the ORIGIN_INWORLD_LOOPS stress run was slain by slimes on loop 3): peaceful on the server too.
					final net.minecraft.server.integrated.IntegratedServer server = mc.getIntegratedServer();
					if (server != null) {
						server.addScheduledTask(() -> server.setDifficultyForAllWorlds(net.minecraft.world.EnumDifficulty.PEACEFUL));
					}
					break;
				}
				case 1: {
					if (iwBench) {
						if (OriginScreenBench.worldStep(mc)) {
							OriginDevShots.grab(mc, dir, "inworld_hud_" + mc.displayWidth + "x" + mc.displayHeight + ".png");
							iwBench = false;
							iw = 4;   // Save and Quit
							iwAt = now + 1500;
						}
						return;
					}
					if (now - iwFrom > IW_LOAD_MS) {
						inWorldEnd(mc, false, "world not playable after " + IW_LOAD_MS / 1000 + " s (screen: "
								+ (mc.currentScreen == null ? "none" : mc.currentScreen.getClass().getSimpleName()) + ", player: "
								+ (mc.thePlayer != null) + ", HUD passes: " + com.origin.client.client.hud.HudElements.passes + ")", onEnd);
						return;
					}
					if (mc.currentScreen instanceof GuiIngameMenu) {
						mc.displayGuiScreen(null);   // lost focus under Xvfb
					}
					if (mc.theWorld == null || mc.thePlayer == null || mc.currentScreen != null) {
						iwAt = now + 250;
						return;
					}
					if (iwHudFrom < 0) {
						iwHudFrom = com.origin.client.client.hud.HudElements.passes;
						iwHudAt = now;
						log("[origin-smoke] in-world: world loaded after " + (now - iwFrom) / 1000 + " s");
					}
					long passes = com.origin.client.client.hud.HudElements.passes - iwHudFrom;
					if (passes < 60 || now - iwHudAt < 8000) {
						iwAt = now + 250;   // 60 real HUD frames, and 8 s for the spawn chunks to draw
						return;
					}
					if (OriginScreenBench.ENABLED) {
						iwBench = true;   // the timed walk takes over from the next tick
						return;
					}
					OriginDevShots.grab(mc, dir, "inworld_hud_" + mc.displayWidth + "x" + mc.displayHeight + ".png");
					log("[origin-smoke] in-world: HUD up (" + passes + " HUD passes)");
					// Every 1.7 Animations hook class is loaded by now (hand, layers, keys, armor);
					// a hook that silently didn't apply (defaultRequire 0) fails the step here.
					String oldAnimMissing = com.origin.client.client.mods.OldAnimations.missingHooks();
					if (!oldAnimMissing.isEmpty()) {
						inWorldEnd(mc, false, "1.7 Animations hooks not applied: " + oldAnimMissing, onEnd);
						return;
					}
					log("[origin-smoke] in-world: 1.7 Animations hooks applied ("
							+ com.origin.client.client.mods.OldAnimations.HOOKS.length + ")");
					// 1.7 Animations shots: a sword given on the integrated server (the inventory syncs
					// back like a real server's; 1.8.9 has no shield), the mod switched on for the shots.
					Mods.setOn(com.origin.client.client.mods.OldAnimations.MOD, true);
					oldAnimSword(mc, true);
					iw = 10;
					iwAt = now + 2000;
					break;
				}
				case 10: {
					OriginDevShots.grab(mc, dir, "inworld_oldanim_idle_" + mc.displayWidth + "x" + mc.displayHeight + ".png");
					// The real use path: runTick's keyBindUseItem.isKeyDown() -> rightClickMouse -> the
					// sword's setItemInUse. No mouse events under Xvfb, so the state stays set.
					KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), true);
					iw = 11;
					iwAt = now + 1200;
					break;
				}
				case 11: {
					log("[origin-smoke] in-world: 1.7 Animations sword block " + (mc.thePlayer != null
							&& com.origin.client.client.mods.OldAnimations.swordBlocking(mc.thePlayer) ? "raised" : "NOT raised"));
					OriginDevShots.grab(mc, dir, "inworld_oldanim_block_" + mc.displayWidth + "x" + mc.displayHeight + ".png");
					KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
					oldAnimSword(mc, false);
					mc.displayGuiScreen(new com.origin.client.client.gui.OriginModMenuScreen(null,
							com.origin.client.client.mods.OldAnimations.MOD));
					iw = 12;
					iwAt = now + 2500;
					break;
				}
				case 12: {
					OriginDevShots.grab(mc, dir, "inworld_oldanim_page_" + mc.displayWidth + "x" + mc.displayHeight + ".png");
					Mods.setOn(com.origin.client.client.mods.OldAnimations.MOD, false);
					mc.displayGuiScreen(null);
					iw = 2;
					iwAt = now + 1000;
					break;
				}
				case 2: {
					mc.displayGuiScreen(new com.origin.client.client.gui.OriginModMenuScreen());
					iw = 3;
					iwAt = now + 2500;
					break;
				}
				case 3: {
					if (!(mc.currentScreen instanceof com.origin.client.client.gui.OriginModMenuScreen)) {
						inWorldEnd(mc, false, "mod menu did not open over the world (screen: "
								+ (mc.currentScreen == null ? "none" : mc.currentScreen.getClass().getSimpleName()) + ")", onEnd);
						return;
					}
					OriginDevShots.grab(mc, dir, "inworld_modmenu_" + mc.displayWidth + "x" + mc.displayHeight + ".png");
					log("[origin-smoke] in-world: mod menu open");
					iw = 4;
					iwAt = now + 1500;
					break;
				}
				case 4: {
					// Vanilla's Save and Quit (GuiIngameMenu.actionPerformed, button 1), then the title.
					mc.displayGuiScreen(null);
					if (mc.theWorld != null) {
						mc.theWorld.sendQuittingDisconnectingPacket();
					}
					mc.loadWorld((net.minecraft.client.multiplayer.WorldClient) null);
					mc.displayGuiScreen(new net.minecraft.client.gui.GuiMainMenu());
					iw = 5;
					iwFrom = now;
					break;
				}
				case 5: {
					if (mc.theWorld == null && mc.getIntegratedServer() == null && OriginDevShots.isTitle(mc.currentScreen)) {
						log("[origin-smoke] in-world: quit clean (saved, back on the title)"
								+ (IW_LOOPS > 1 ? " [loop " + iwLoop + "/" + IW_LOOPS + "]" : ""));
						if (iwLoop < IW_LOOPS) {
							iwLoop++;
							iw = 0;
							iwHudFrom = -1;
							iwAt = now + 500;
							return;
						}
						inWorldEnd(mc, true, "", onEnd);
						return;
					}
					if (now - iwFrom > IW_QUIT_MS) {
						inWorldEnd(mc, false, "Save and Quit did not reach the title in " + IW_QUIT_MS / 1000 + " s", onEnd);
						return;
					}
					iwAt = now + 250;
					break;
				}
				default:
					break;
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.error("[origin-smoke] in-world step {} threw", iw, t);
			inWorldEnd(mc, false, "step " + iw + " threw " + t, onEnd);
		}
	}

	/** A diamond sword in the selected hotbar slot (or the slot cleared), set on the integrated server. */
	private static void oldAnimSword(Minecraft mc, final boolean give) {
		final net.minecraft.server.integrated.IntegratedServer server = mc.getIntegratedServer();
		if (server == null || mc.thePlayer == null) {
			return;
		}
		final java.util.UUID id = mc.thePlayer.getUniqueID();
		server.addScheduledTask(() -> {
			net.minecraft.entity.player.EntityPlayerMP sp = server.getConfigurationManager().getPlayerByUUID(id);
			if (sp != null) {
				sp.inventory.setInventorySlotContents(sp.inventory.currentItem, give
						? new net.minecraft.item.ItemStack(net.minecraft.init.Items.diamond_sword) : null);
			}
		});
	}

	private static void inWorldEnd(Minecraft mc, boolean pass, String reason, Runnable onEnd) {
		iwDone = true;
		try {
			if (iwLimitUnfocused != null) {
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", iwLimitUnfocused);
			}
			if (iwPauseOnLostFocus != null) {
				mc.gameSettings.pauseOnLostFocus = iwPauseOnLostFocus;
			}
			if (iwDifficulty != null) {
				mc.gameSettings.difficulty = iwDifficulty;
			}
		} catch (Throwable ignored) {
		}
		if (pass) {
			log("[origin-smoke] in-world: PASS");
		} else {
			com.origin.client.OriginClient.LOGGER.error("[origin-smoke] in-world: FAIL {}", reason);
		}
		try {
			onEnd.run();
		} finally {
			mc.shutdown();
		}
	}

	private static String name(Object screen) {
		return screen == null ? "the game" : screen.getClass().getSimpleName();
	}

	/** Disconnect on the open pause menu, through the same Forge event a real click posts. */
	private static net.minecraft.client.gui.GuiScreen clickDisconnect(Minecraft mc) {
		java.util.List<net.minecraft.client.gui.GuiButton> buttons =
				((com.origin.client.client.mixin.menus.GuiScreenAccessor) mc.currentScreen).originclient$buttonList();
		for (net.minecraft.client.gui.GuiButton b : buttons) {
			if (b.id == 1) {
				net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(
						new net.minecraftforge.client.event.GuiScreenEvent.ActionPerformedEvent.Pre(mc.currentScreen, b, buttons));
				break;
			}
		}
		return mc.currentScreen;
	}

	/** An Esc press and release in LWJGL's own key queue (no window focus needed), read by the next tick like a real key. */
	private static void queueEsc() throws Exception {
		java.lang.reflect.Field f = org.lwjgl.input.Keyboard.class.getDeclaredField("readBuffer");
		f.setAccessible(true);
		java.nio.ByteBuffer queue = (java.nio.ByteBuffer) f.get(null);
		queue.compact();
		for (int down = 1; down >= 0; down--) {
			queue.putInt(org.lwjgl.input.Keyboard.KEY_ESCAPE).put((byte) down).putInt(down == 1 ? 27 : 0)
					.putLong(System.nanoTime()).put((byte) 0);
		}
		queue.flip();
	}

	private static void log(String msg) {
		com.origin.client.OriginClient.LOGGER.info(msg);
	}
}
