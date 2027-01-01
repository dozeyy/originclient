package com.origin.client.client;

import com.origin.client.client.mods.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.resources.language.I18n;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;

/**
 * DEV-ONLY in-world captures for dev-shots.yml (ORIGIN_SHOTS_SET=world): the
 * design set never enters a world, so world-render bugs (Color Saturation's
 * black world / white vignette, 2026-10-12) were invisible to it. This walks
 * the game's own screens -- Select World -> "Create New World" -> "Create New
 * World" -- by pressing the buttons by their translated label (the same keys
 * on every version), waits for the world to draw, then captures it with Color
 * Saturation off and on, then the in-world features (DevFeatureShots: every HUD
 * readout, Hitbox, Rain and Snow, Motion Blur, Nametags in F5), Armor Status'
 * hotbar slots and Broken Shield Tint (armorShieldStep), then your player in third person wearing head, face
 * and back items from every side (with and without the skin's outer layer:
 * the cosmetics fit over it), the pause menu, the Cosmetics window and a demo
 * party (Party HUD, markers, a ping), and quits.
 *
 * PER-VERSION DELTA (1.21.11), the same swaps OriginDevShots makes:
 *   * the window is sized with GLFW.glfwSetWindowSize on Window.handle();
 *   * AbstractButton.onPress takes the triggering input (1.21.9): an Enter
 *     KeyEvent, as this module's PauseScreenMixin synthesises;
 *   * Screenshot.grab is the dated-file form, written on the IO thread, so each
 *     capture waits for its new PNG and renames it to the shot's name before
 *     the next step runs.
 */
final class OriginDevWorld {
	private OriginDevWorld() {
	}

	private static int phase = 0;
	private static long nextAt = 0;
	private static long loadedAt = 0;
	// the capture waiting for its PNG: its name, the PNGs that existed before it, tries
	private static String pending = null;
	private static Set<String> before = new HashSet<>();
	private static int renameTries = 0;
	// frames the pause menu has drawn since phase 30 opened it; -1 = not counting
	private static int pauseFrames = -1;

	static void tick(Minecraft mc, String dir) {
		long now = System.currentTimeMillis();
		if (terrainSpin && mc.player != null) {
			// Shader terrain "moving camera" window: turn 3 degrees every client tick.
			mc.player.setYRot(mc.player.getYRot() + 3f);
		}
		if (hrSlide && mc.player != null) {
			// Half-Rate Shadows "moving camera" window: slide sideways 0.1 block every client tick, height fixed.
			mc.player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
			mc.player.setPos(mc.player.getX() + hrDx, hrY, mc.player.getZ() + hrDz);
		}
		asTick(mc);
		if (pauseFrames > 0) {
			// The tick after the pause menu's first drawn frame: the picture on screen is still that frame.
			log("[dev-shots] pause menu: shooting drawn frame " + pauseFrames);
			pauseFrames = -1;
			grab(mc, dir, "pause_first_frame_1920x1080.png");
			return;
		}
		if (now < nextAt) {
			return;
		}
		nextAt = now + 1000;
		try {
			if (pending != null && !finishGrab(dir)) {
				nextAt = now + 250;   // the PNG isn't written yet
				return;
			}
			if (phase == 0) {
				// Title is up (OriginDevShots waited for it): open Select World.
				GLFW.glfwSetWindowSize(mc.getWindow().handle(), 1920, 1080);
				mc.resizeGui();
				mc.setScreen(new SelectWorldScreen(new TitleScreen()));
				phase = 1;
				return;
			}
			if (phase == 1) {
				if (mc.level == null) {
					// Select World / Create World: press "Create New World" wherever it is.
					if (mc.screen != null && press(mc, I18n.get("selectWorld.create"))) {
						log("[dev-shots] pressed Create New World on " + mc.screen.getClass().getSimpleName());
					}
					return;
				}
				if (mc.screen instanceof PauseScreen) {
					mc.setScreen(null);   // lost focus under Xvfb
				}
				if (mc.player == null || mc.screen != null) {
					return;
				}
				if (loadedAt == 0) {
					loadedAt = now;
					// The feature shots' stage goes up now, so its chunks re-mesh during the 20 s spawn wait.
					featureScene(mc);
					return;
				}
				if (now - loadedAt < 20000) {
					return;   // let the chunks around spawn build and draw
				}
				grab(mc, dir, "world_off_1920x1080.png");
				Mods.setOn("colorsaturation", true);
				Mods.set("colorsaturation", "saturation", 1.8);
				phase = 2;
				nextAt = now + 2500;
				return;
			}
			if (phase == 2) {
				if (mc.screen instanceof PauseScreen) {
					mc.setScreen(null);
				}
				grab(mc, dir, "world_sat_1920x1080.png");
				Mods.set("colorsaturation", "saturation", 1.0);
				Mods.set("colorsaturation", "brightness", 1.4);
				phase = 3;
				nextAt = now + 2500;
				return;
			}
			if (phase == 3) {
				grab(mc, dir, "world_bright_1920x1080.png");
				Mods.setOn("colorsaturation", false);
				// The Origin features that only show in a world (DevFeatureShots), then the rest.
				phase = 20;
				return;
			}
			if (phase == 20) {
				if (featureStep(mc, dir)) {
					return;
				}
				// With a shader pack on (dev-shots shaderpack=true), measure the shader speed-ups first.
				phase = com.origin.client.client.shaders.IrisBridge.currentPack() != null ? 40 : 25;
				return;
			}
			if (phase >= 40 && phase < 70) {
				if (phase < 45 ? shadowLimitStep(mc, dir)
						: phase < 53 && com.origin.client.client.render.SodiumIrisBuilds.SMART_TERRAIN ? smartTerrainStep(mc, dir)
						: shaderTerrainStep(mc, dir)) {
					return;
				}
				phase = 25;
				return;
			}
			if (phase == 25) {
				if (armorShieldStep(mc, dir)) {
					return;
				}
				phase = 30;
				return;
			}
			if (phase == 30) {
				if (fitStep(mc, dir)) {
					return;
				}
				// A big server's player list: 70 players with long ranked names must stay inside the screen
				var listed = mc.getConnection().getListedOnlinePlayers();
				for (int i = listed.size(); i < 70; i++) {
					var p = new net.minecraft.client.multiplayer.PlayerInfo(new com.mojang.authlib.GameProfile(
							java.util.UUID.nameUUIDFromBytes(("dev" + i).getBytes()), "LongPlayerName" + (10 + i)), false);
					p.setTabListDisplayName(net.minecraft.network.chat.Component.literal(i % 3 == 0 ? "[MVP++] " : "")
							.withStyle(net.minecraft.ChatFormatting.GOLD).append(p.getProfile().name()));
					listed.add(p);
				}
				showTabList = true;
				phase = 91;
				nextAt = now + 2000;
				return;
			}
			if (phase == 91) {
				if (mc.screen instanceof PauseScreen) {
					mc.setScreen(null);
				}
				grab(mc, dir, "tablist_70_1920x1080.png");
				showTabList = false;
				phase = 92;
				return;
			}
			if (phase == 92) {
				phase = 70;   // the last fit shot is saved and renamed first: the first-frame shot takes its slot
				return;
			}
			if (phase == 70) {
				// The pause menu (its Cosmetics button sits among vanilla's buttons).
				// Its very first frame is shot too: the Mods | Origin row must already be in it.
				mc.setScreen(new PauseScreen(true));
				pauseFrames = 0;
				net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.afterExtract(mc.screen).register((s, g, mx, my, t) -> {
					if (pauseFrames >= 0) {
						pauseFrames++;
					}
				});
				phase = 4;
				nextAt = now + 1500;
				return;
			}
			if (phase == 4) {
				grab(mc, dir, "pause_1920x1080.png");
				// The Cosmetics window over the world: its preview is the real player here.
				mc.setScreen(new com.origin.client.client.gui.CosmeticsScreen(null));
				phase = 5;
				nextAt = now + 2500;
				return;
			}
			if (phase == 5) {
				grab(mc, dir, "cosmetics_world_1920x1080.png");
				phase = 6;
				return;
			}
			if (phase == 6) {
				// Friends & Party: a demo party standing in front of the camera, with a ping
				mc.setScreen(null);
				com.origin.client.client.social.SocialDemo.install(true);
				phase = 7;
				nextAt = now + 2500;
				return;
			}
			if (phase == 7) {
				if (mc.screen instanceof PauseScreen) {
					mc.setScreen(null);
				}
				grab(mc, dir, "party_world_1920x1080.png");
				phase = 8;
				return;
			}
			if (phase == 8) {
				// 26.x extra: the world-geometry overlays (submitted from
				// COLLECT_SUBMITS) -- chunk borders + the Origin block outline/overlay,
				// looking down at the ground so a block is targeted.
				com.origin.client.client.social.SocialDemo.clear();
				Mods.setOn("chunkborders", true);
				Mods.setOn("blockoverlay", true);
				Mods.set("blockoverlay", "outline", true);
				Mods.set("blockoverlay", "overlay", true);
				// Vivid colours so the overlays read on any biome (a snowy seed hid
				// the default white outline/overlay completely).
				Mods.set("blockoverlay", "color", (double) 0xFFFF3030);
				Mods.set("blockoverlay", "overlayColor", (double) 0x66FF3030);
				mc.player.setXRot(55f);
				phase = 9;
				nextAt = now + 2500;
				return;
			}
			if (phase == 9) {
				if (mc.screen instanceof PauseScreen) {
					mc.setScreen(null);
				}
				grab(mc, dir, "overlays_world_1920x1080.png");
				// The Right Shift HUD editor over the world: its widget previews (Cooldowns'
				// ender pearl + shield, Armor's diamond set) must draw real item icons in a
				// world too, not only the title screen's display stacks (gui/ItemStacks).
				mc.player.setXRot(0f);
				mc.setScreen(new com.origin.client.client.hud.HudEditorScreen(true));
				phase = 12;
				nextAt = now + 2500;
				return;
			}
			if (phase == 12) {
				grab(mc, dir, "rshift_world_1920x1080.png");
				phase = 71;
				return;
			}
			if (phase >= 71 && phase < 80) {
				nextAt = now + mapStep(mc, dir);
				return;
			}
			if (phase == 10) {
				com.origin.client.OriginClient.LOGGER.info("[dev-shots] done — world set in {}", dir);
				phase = 11;
				mc.stop();
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("[dev-shots] world step {} failed", phase, t);
			phase = 11;
			mc.stop();
		}
	}

	/**
	 * The map after moving: each changed 16x16 chunk is uploaded on its own (MinimapData.uploadRegion), so a wrong
	 * offset shows as shuffled or stale tiles. Full map, then 80 blocks east with it open (the same land must sit
	 * 80 blocks further left), then the HUD minimap after another 48. From y 200 in spectator: no cave view, no
	 * falling. Returns the wait before the next step in ms.
	 */
	private static long mapStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		var server = mc.getSingleplayerServer();
		switch (phase) {
			case 71 -> {
				mc.setScreen(null);
				Mods.setOn("chunkborders", false);
				Mods.setOn("minimap", true);
				run(server, "gamemode spectator @a", "execute as @a at @s run tp @s ~ 200 ~");
				phase = 72;
				return 5000;
			}
			case 72 -> {
				mc.setScreen(new com.origin.client.client.minimap.MinimapScreen());
				phase = 73;
				return 6000;
			}
			case 73 -> {
				grab(mc, dir, "fullmap_before_1920x1080.png");
				run(server, "execute as @a at @s run tp @s ~80 ~ ~");
				phase = 74;
				return 1000;
			}
			case 74 -> {
				grab(mc, dir, "fullmap_moved_1920x1080.png");
				phase = 75;
				return 6000;
			}
			case 75 -> {
				grab(mc, dir, "fullmap_settled_1920x1080.png");
				mc.setScreen(null);
				run(server, "execute as @a at @s run tp @s ~48 ~ ~");
				phase = 76;
				return 2500;
			}
			case 76 -> {
				grab(mc, dir, "minimap_moved_1920x1080.png");
				phase = 10;
				return 1000;
			}
			default -> {
			}
		}
		phase = 10;
		return 1000;
	}

	// ======== Shader speed-up measurement (only with a shader pack active: dev-shots shaderpack=true) ========
	// PER-VERSION (26.1): screens via mc.screen/setScreen, the HUD via options.hideGui, gamerules
	// advance_time / advance_weather, Iris's shadow depth texture id via GlTexture.glId(). On Sodium 0.9.2
	// (26.1.2) there is no Smart Terrain toggle (render/ShadowTerrainStats says why), so shaderTerrainStep's
	// phases measure the main-pass chunk list rebuilds that toggle would have saved: ~0 while standing still.
	// On Sodium 0.8.9 + Iris 1.10.9 (26.1 / 26.1.1) smartTerrainStep measures the toggle OFF vs ON instead.

	// ---- Limit Far Shadows ----
	// A fixed test scene -- 8 still pigs and 8 chests on each ring at 8/24/40/56/72 blocks -- then the
	// shadow-pass caster counts per frame with the limit OFF, and ON at 32 blocks. CPU-side counts of
	// what Iris asked to draw into the shadow map; no timings.
	private static final int[] RINGS = {8, 24, 40, 56, 72};
	private static long snapFrames, snapSeenE, snapSkipE, snapSeenBE, snapSkipBE;
	private static String offResult;

	private static void run(net.minecraft.server.MinecraftServer server, String... cmds) {
		server.execute(() -> {
			var src = server.createCommandSourceStack().withSuppressedOutput();
			for (String c : cmds) {
				server.getCommands().performPrefixedCommand(src, c);
			}
		});
	}

	private static boolean shadowLimitStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		if (phase == 40) {
			var server = mc.getSingleplayerServer();
			if (server == null || mc.player == null) {
				return false;
			}
			net.minecraft.core.BlockPos p = mc.player.blockPosition();
			java.util.List<String> cmds = new java.util.ArrayList<>();
			for (int r : RINGS) {
				for (int i = 0; i < 8; i++) {
					double a = Math.PI * 2 * i / 8;
					int x = p.getX() + (int) Math.round(Math.cos(a) * r);
					int z = p.getZ() + (int) Math.round(Math.sin(a) * r);
					cmds.add("setblock " + x + " " + (p.getY() + 1) + " " + z + " minecraft:chest");
					cmds.add("summon minecraft:pig " + x + " " + (p.getY() + 3) + " " + z
							+ " {NoAI:1b,Invulnerable:1b,Silent:1b,Tags:[\"origin_shadowtest\"]}");
				}
			}
			run(server, cmds.toArray(new String[0]));
			log("[shadow-limit] test scene: 40 pigs + 40 chests on rings " + java.util.Arrays.toString(RINGS) + " around " + p.toShortString());
			Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.ShadowCasterLimit.KEY_ON, false);
			phase = 41;
			nextAt = System.currentTimeMillis() + 5000;   // let the client receive and draw the scene
			return true;
		}
		if (phase == 41 || phase == 43) {
			snapshot();
			phase++;
			nextAt = System.currentTimeMillis() + 4000;   // average over ~4 s of frames
			return true;
		}
		if (phase == 42) {
			offResult = measured();
			grab(mc, dir, "shadowlimit_off_1920x1080.png");
			Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.ShadowCasterLimit.KEY_DISTANCE, 32.0);
			Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.ShadowCasterLimit.KEY_ON, true);
			phase = 43;
			nextAt = System.currentTimeMillis() + 1500;
			return true;
		}
		if (phase == 44) {
			String on = measured();
			grab(mc, dir, "shadowlimit_on_1920x1080.png");
			log("[shadow-limit] OFF: " + offResult);
			log("[shadow-limit] ON @32 blocks: " + on);
			log("[shadow-limit] F3: " + com.origin.client.client.render.ShadowCasterLimit.debugLine());
			Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.ShadowCasterLimit.KEY_ON, false);
			var server = mc.getSingleplayerServer();
			if (server != null) {
				run(server, "kill @e[tag=origin_shadowtest]");
			}
			phase = 45;   // next: shader terrain (main-list rebuilds), Off-Map, Half-Rate
			return true;
		}
		return false;
	}

	// ---- Shader terrain: main-pass chunk list rebuilds (why no Smart Terrain toggle), then Off-Map, Half-Rate ----
	// Time, weather, ticking and clouds frozen, HUD hidden, camera fixed, render distance 3 (CI renders at
	// a few fps; a 12-chunk world is still loading minutes in).
	private static boolean terrainSpin;
	private static long stFrames, stOutOfGraph, stReadTree, stAsync, stShadowWalks, stShadowNs;
	private static net.minecraft.core.BlockPos stEdit;
	private static net.minecraft.client.CloudStatus stClouds;
	private static int stRenderDistance = -1;
	private static boolean stHidHud;
	private static String stStill, stOnEdit, stMove;

	// ---- Smart Terrain Updates (Sodium 0.8.9 + Iris 1.10.9: 26.1 / 26.1.1 only; SodiumIrisBuilds.SMART_TERRAIN) ----
	// PER-VERSION (26.1): ported from 1.21.11's smartTerrainStep. Phases 45-52 measure chunk-graph walks per
	// frame and their CPU time with the feature OFF and ON, standing still and turning (same frozen scene as
	// shaderTerrainStep), then hand over to Off-Map Shadows at 53. Two OFF frames give the noise floor for the
	// OFF-vs-ON pixel diff; a block placed in view while ON proves an edit forces a fresh walk.
	// Entity culling: pigs in a sealed underground pocket in view but behind terrain (Sodium culls them),
	// plus pigs on the surface in view. The per-frame entity culling results must be identical OFF and ON.
	private static long smWalks, smReused, smMainNs, smRestoreNs, smShadowWalksSt, smShadowNsSt;
	private static String smOffStill, smOnStill, smOnEdit, smOnMove;

	private static boolean smartTerrainStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		var server = mc.getSingleplayerServer();
		if (server == null || mc.player == null) {
			return false;
		}
		String key = com.origin.client.client.render.SmartTerrainUpdates.KEY_ON;
		switch (phase) {
			case 45 -> {
				run(server, "gamerule advance_time false", "gamerule advance_weather false",
						"time set 6000", "weather clear", "tick freeze");
				stClouds = mc.options.cloudStatus().get();
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				if (!mc.options.hideGui) {
					mc.options.hideGui = !mc.options.hideGui;
					stHidHud = true;
				}
				mc.player.setXRot(25f);
				Mods.set(Mods.PERFORMANCE_ID, key, false);
				smEntityScene(mc, server);
				stRenderDistance = mc.options.renderDistance().get();
				mc.options.renderDistance().set(3);
				nextAt = System.currentTimeMillis() + 25000;
			}
			case 46 -> {
				grab(mc, dir, "terrain_off_a_1920x1080.png");
				smSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 47 -> {
				smOffStill = smMeasured();
				grab(mc, dir, "terrain_off_b_1920x1080.png");
				Mods.set(Mods.PERFORMANCE_ID, key, true);
				nextAt = System.currentTimeMillis() + 2000;
			}
			case 48 -> {
				smSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 49 -> {
				smOnStill = smMeasured();
				grab(mc, dir, "terrain_on_1920x1080.png");
				// A gold block 4 blocks along the view (center of the shot): Sodium schedules a rebuild, so the
				// next main frame must walk again and the block must show up.
				net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
				stEdit = net.minecraft.core.BlockPos.containing(mc.player.getEyePosition().add(look.scale(4)));
				net.minecraft.core.BlockPos at = stEdit;
				run(server, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:gold_block");
				smSnap();
				nextAt = System.currentTimeMillis() + 3000;
			}
			case 50 -> {
				smOnEdit = smMeasured();
				grab(mc, dir, "terrain_on_edit_1920x1080.png");
				terrainSpin = true;
				smSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 51 -> {
				smOnMove = smMeasured();
				Mods.set(Mods.PERFORMANCE_ID, key, false);
				smSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 52 -> {
				String offMove = smMeasured();
				terrainSpin = false;
				log("[smart-terrain] OFF still: " + smOffStill);
				log("[smart-terrain] ON still: " + smOnStill);
				log("[smart-terrain] ON block edit: " + smOnEdit);
				log("[smart-terrain] ON turning: " + smOnMove);
				log("[smart-terrain] OFF turning: " + offMove);
				log("[smart-terrain] hooks seen: " + com.origin.client.client.render.SmartTerrainUpdates.hooksLine()
						+ " | player alive=" + mc.player.isAlive());
				log("[smart-terrain] F3: " + com.origin.client.client.render.SmartTerrainUpdates.debugLine());
				net.minecraft.core.BlockPos at = stEdit;
				if (at != null) {
					run(server, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:air");
				}
				run(server, "kill @e[tag=origin_stutest]");
				com.origin.client.client.render.SmartTerrainUpdates.hiddenSection = Long.MIN_VALUE;
				omScene(mc, server);
				nextAt = System.currentTimeMillis() + 6000;   // let the client receive the test pigs
			}
			default -> {
				return false;
			}
		}
		phase++;   // 52 -> 53: shaderTerrainStep takes over with Off-Map Shadows
		return true;
	}

	/** The entity-culling scene (see the comment above smartTerrainStep). Built before the settle wait. */
	private static void smEntityScene(Minecraft mc, net.minecraft.server.MinecraftServer server) {
		double yaw = Math.toRadians(mc.player.getYRot());
		double hx = -Math.sin(yaw), hz = Math.cos(yaw);   // horizontal view direction
		net.minecraft.world.phys.Vec3 eye = mc.player.getEyePosition();
		// Pocket 28 ahead, 28 down: 20 degrees under the view centre at pitch 25, inside the frustum, and every
		// filled section off the player's own block column on at least one axis.
		int sx = net.minecraft.core.SectionPos.blockToSectionCoord(eye.x + hx * 28);
		int sy = net.minecraft.core.SectionPos.blockToSectionCoord(eye.y - 28);
		int sz = net.minecraft.core.SectionPos.blockToSectionCoord(eye.z + hz * 28);
		java.util.List<String> cmds = new java.util.ArrayList<>();
		// Sodium's walk enters a section only through a face of a visited neighbour that connects to it, so
		// solid stone in the pocket section and its 6 face neighbours seals it off whatever caves are around.
		int[][] cells = {{0, 0, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
		for (int[] d : cells) {
			int x0 = (sx + d[0]) * 16, y0 = (sy + d[1]) * 16, z0 = (sz + d[2]) * 16;
			cmds.add("fill " + x0 + " " + y0 + " " + z0 + " " + (x0 + 15) + " " + (y0 + 15) + " " + (z0 + 15) + " minecraft:stone");
		}
		com.origin.client.client.render.SmartTerrainUpdates.hiddenSection = net.minecraft.core.SectionPos.asLong(sx, sy, sz);
		int cx = sx * 16, cy = sy * 16, cz = sz * 16;
		cmds.add("fill " + (cx + 1) + " " + (cy + 1) + " " + (cz + 1) + " " + (cx + 14) + " " + (cy + 14) + " " + (cz + 14) + " minecraft:air");
		String nbt = "{NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"origin_stutest\",\""
				+ com.origin.client.client.render.SmartTerrainUpdates.HIDDEN_TAG + "\"]}";
		for (int i = 0; i < 4; i++) {
			cmds.add("summon minecraft:pig " + (cx + 4.5 + i * 2) + " " + (cy + 1) + " " + (cz + 8.5) + " " + nbt);
		}
		double px = -hz, pz = hx;   // perpendicular, for a row of surface pigs across the view
		server.execute(() -> {
			var src = server.createCommandSourceStack().withSuppressedOutput();
			for (String c : cmds) {
				server.getCommands().performPrefixedCommand(src, c);
			}
			var level = server.overworld();
			for (int i = -1; i <= 1; i++) {
				int x = net.minecraft.util.Mth.floor(eye.x + hx * 7 + px * i * 2.5);
				int z = net.minecraft.util.Mth.floor(eye.z + hz * 7 + pz * i * 2.5);
				int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
				server.getCommands().performPrefixedCommand(src, "summon minecraft:pig " + (x + 0.5) + " " + y + " " + (z + 0.5)
						+ " {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"origin_stutest\"]}");
			}
		});
		log("[smart-terrain] entity scene: pocket section " + sx + "," + sy + "," + sz + " (4 hidden pigs), 3 surface pigs 7 ahead");
	}

	private static void smSnap() {
		stFrames = com.origin.client.client.hud.FrameStats.frames();
		smWalks = com.origin.client.client.render.SmartTerrainUpdates.totalMainWalks;
		smReused = com.origin.client.client.render.SmartTerrainUpdates.totalReused;
		smMainNs = com.origin.client.client.render.SmartTerrainUpdates.totalMainNanos;
		smShadowWalksSt = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks;
		smShadowNsSt = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos;
		smRestoreNs = com.origin.client.client.render.SmartTerrainUpdates.totalRestoreNanos;
		com.origin.client.client.render.SmartTerrainUpdates.resetWhy();
		com.origin.client.client.render.SmartTerrainUpdates.entityWindowReset();
	}

	/** Since smSnap(): frames, main walks run vs reused, CPU ms per main walk / shadow walk / restore. CPU-side only. */
	private static String smMeasured() {
		long f = com.origin.client.client.hud.FrameStats.frames() - stFrames;
		long w = com.origin.client.client.render.SmartTerrainUpdates.totalMainWalks - smWalks;
		long r = com.origin.client.client.render.SmartTerrainUpdates.totalReused - smReused;
		long mainNs = com.origin.client.client.render.SmartTerrainUpdates.totalMainNanos - smMainNs;
		long sw = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks - smShadowWalksSt;
		long shNs = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos - smShadowNsSt;
		long reNs = com.origin.client.client.render.SmartTerrainUpdates.totalRestoreNanos - smRestoreNs;
		return String.format(java.util.Locale.ROOT,
				"frames=%d mainWalks=%d reused=%d mainWalkMs/frame=%.3f (%.3f per walk) shadowWalks=%d shadowWalkMs=%.3f restoreMs/reuse=%.4f",
				f, w, r, f == 0 ? 0.0 : mainNs / 1e6 / f, w == 0 ? 0.0 : mainNs / 1e6 / w,
				sw, sw == 0 ? 0.0 : shNs / 1e6 / sw, r == 0 ? 0.0 : reNs / 1e6 / r)
				+ " " + com.origin.client.client.render.SmartTerrainUpdates.entityLine()
				+ " " + com.origin.client.client.render.SmartTerrainUpdates.whyLine();
	}

	private static boolean shaderTerrainStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		var server = mc.getSingleplayerServer();
		if (server == null || mc.player == null) {
			return false;
		}
		switch (phase) {
			case 45 -> {
				run(server, "gamerule advance_time false", "gamerule advance_weather false",
						"time set 6000", "weather clear", "tick freeze");
				stClouds = mc.options.cloudStatus().get();
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				if (!mc.options.hideGui) {
					mc.options.hideGui = !mc.options.hideGui;
					stHidHud = true;
				}
				mc.player.setXRot(25f);
				stRenderDistance = mc.options.renderDistance().get();
				mc.options.renderDistance().set(3);
				nextAt = System.currentTimeMillis() + 25000;
			}
			case 46 -> {
				grab(mc, dir, "terrain_still_1920x1080.png");
				stSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 47 -> {
				stStill = stMeasured();
				// A gold block 4 blocks along the view: Sodium schedules a rebuild, so the main list must
				// update (counted) and the block must show up.
				net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
				stEdit = net.minecraft.core.BlockPos.containing(mc.player.getEyePosition().add(look.scale(4)));
				net.minecraft.core.BlockPos at = stEdit;
				run(server, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:gold_block");
				stSnap();
				nextAt = System.currentTimeMillis() + 3000;
			}
			case 48 -> {
				stOnEdit = stMeasured();
				grab(mc, dir, "terrain_edit_1920x1080.png");
				terrainSpin = true;
				stSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 49 -> {
				stMove = stMeasured();
				terrainSpin = false;
				log("[smart-terrain] no toggle on 26.1.2 (Sodium 0.9.2 + Iris 1.11.4 keep the main list across the shadow pass)");
				log("[smart-terrain] still: " + stStill);
				log("[smart-terrain] block edit: " + stOnEdit);
				log("[smart-terrain] turning: " + stMove);
				log("[smart-terrain] F3: " + com.origin.client.client.render.ShadowTerrainStats.debugLine());
				net.minecraft.core.BlockPos at = stEdit;
				if (at != null) {
					run(server, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:air");
				}
				omScene(mc, server);
				phase = 52;   // phase++ below -> 53, Off-Map Shadows
				nextAt = System.currentTimeMillis() + 6000;   // let the client receive the test pigs
			}
			// ---- Off-Map Shadows (same frozen scene): shadow-pass sections/entities OFF vs ON, plus a
			// readback of Iris's shadow depth texture so the shadow map itself is compared texel by texel.
			case 53 -> {
				omSnap();
				omDepthA = omReadShadowDepth();
				grab(mc, dir, "offmap_off_a_1920x1080.png");
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 54 -> {
				omOff = omMeasured();
				omDepthB = omReadShadowDepth();
				grab(mc, dir, "offmap_off_b_1920x1080.png");
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.OffMapShadows.KEY_ON, true);
				nextAt = System.currentTimeMillis() + 2000;
			}
			case 55 -> {
				omSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 56 -> {
				String on = omMeasured();
				float[] depthOn = omReadShadowDepth();
				grab(mc, dir, "offmap_on_1920x1080.png");
				log("[off-map] OFF: " + omOff);
				log("[off-map] ON: " + on);
				log("[off-map] shadow depth OFF a vs OFF b: " + omDepthDiff(omDepthA, omDepthB));
				log("[off-map] shadow depth OFF b vs ON: " + omDepthDiff(omDepthB, depthOn));
				log("[off-map] F3: " + com.origin.client.client.render.OffMapShadows.debugLine());
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.OffMapShadows.KEY_ON, false);
				omDepthA = omDepthB = null;
				// Creative so the slide below can hover without the server's floating check.
				run(server, "gamemode creative @a");
				nextAt = System.currentTimeMillis() + 3000;
			}
			// ---- Half-Rate Shadows (same frozen scene, pigs kept as shadow casters): shadow maps kept vs
			// drawn OFF vs ON, the shadow depth texture after a KEPT frame vs OFF, a slow sideways slide
			// (kept/drawn + the swim check), then a block edit and a teleport must each force a redraw.
			case 57 -> {
				hrSnap();
				omDepthA = omReadShadowDepth();
				grab(mc, dir, "halfrate_off_a_1920x1080.png");
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 58 -> {
				hrOffStill = hrMeasured();
				omDepthB = omReadShadowDepth();
				grab(mc, dir, "halfrate_off_b_1920x1080.png");
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.HalfRateShadows.KEY_ON, true);
				nextAt = System.currentTimeMillis() + 2000;
			}
			case 59 -> {
				hrSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			case 60 -> {
				// Read the shadow map right after a frame that KEPT it (no clear, no draw): a skipped clear
				// that was not really skipped would show here as an empty map.
				if (!com.origin.client.client.render.HalfRateShadows.devLastKept && hrTries++ < 100) {
					nextAt = System.currentTimeMillis() + 20;
					return true;
				}
				hrOnStill = hrMeasured() + " readAfterKeptFrame=" + com.origin.client.client.render.HalfRateShadows.devLastKept;
				float[] depthOn = omReadShadowDepth();
				hrDepthOffOff = omDepthDiff(omDepthA, omDepthB);
				hrDepthOffOn = omDepthDiff(omDepthB, depthOn);
				grab(mc, dir, "halfrate_on_still_1920x1080.png");
				omDepthA = omDepthB = null;
				hrF3 = com.origin.client.client.render.HalfRateShadows.debugLine();
				// The slide: sideways (perpendicular to the view), 0.1 block per client tick.
				double yaw = Math.toRadians(mc.player.getYRot());
				hrDx = Math.cos(yaw) * 0.1;
				hrDz = Math.sin(yaw) * 0.1;
				hrY = mc.player.getY();
				mc.player.getAbilities().flying = true;
				com.origin.client.client.render.HalfRateShadows.devMaxErrFixed = 0;
				com.origin.client.client.render.HalfRateShadows.devMaxErrFresh = 0;
				com.origin.client.client.render.HalfRateShadows.devSwimSamples = 0;
				hrSlide = true;
				hrSnap();
				nextAt = System.currentTimeMillis() + 5000;
			}
			case 61 -> {
				grab(mc, dir, "halfrate_on_move_1920x1080.png");
				nextAt = System.currentTimeMillis() + 3000;
			}
			case 62 -> {
				hrOnMove = hrMeasured() + String.format(java.util.Locale.ROOT, " swimSamples=%d swimErrWithFix=%.5f swimErrWithoutFix=%.5f",
						com.origin.client.client.render.HalfRateShadows.devSwimSamples,
						com.origin.client.client.render.HalfRateShadows.devMaxErrFixed,
						com.origin.client.client.render.HalfRateShadows.devMaxErrFresh);
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.HalfRateShadows.KEY_ON, false);
				hrSnap();
				nextAt = System.currentTimeMillis() + 2000;
			}
			case 63 -> {
				grab(mc, dir, "halfrate_off_move_1920x1080.png");
				nextAt = System.currentTimeMillis() + 3000;
			}
			case 64 -> {
				hrOffMove = hrMeasured();
				hrSlide = false;
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.HalfRateShadows.KEY_ON, true);
				nextAt = System.currentTimeMillis() + 5000;   // settle after the slide's chunk loads
			}
			case 65 -> {
				// Block edit: a gold block 4 blocks along the view; the redraws it forces count as "chunks".
				hrSnap();
				net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
				hrEdit = net.minecraft.core.BlockPos.containing(mc.player.getEyePosition().add(look.scale(4)));
				net.minecraft.core.BlockPos at = hrEdit;
				run(server, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:gold_block");
				nextAt = System.currentTimeMillis() + 3000;
			}
			case 66 -> {
				hrOnEdit = hrMeasured();
				grab(mc, dir, "halfrate_on_edit_1920x1080.png");
				// Teleport 20 blocks sideways (client-side move, like a /tp landing): must count as a jump.
				hrSnap();
				mc.player.setPos(mc.player.getX() + hrDx * 200, hrY, mc.player.getZ() + hrDz * 200);
				nextAt = System.currentTimeMillis() + 3000;
			}
			case 67 -> {
				String onTp = hrMeasured();
				log("[half-rate] OFF still: " + hrOffStill);
				log("[half-rate] ON still: " + hrOnStill);
				log("[half-rate] shadow depth OFF a vs OFF b (baseline): " + hrDepthOffOff);
				log("[half-rate] shadow depth OFF vs ON (read after a kept frame): " + hrDepthOffOn);
				log("[half-rate] ON sliding: " + hrOnMove);
				log("[half-rate] OFF sliding: " + hrOffMove);
				log("[half-rate] ON block edit: " + hrOnEdit);
				log("[half-rate] ON teleport 20 blocks: " + onTp);
				log("[half-rate] F3: " + hrF3);
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.HalfRateShadows.KEY_ON, false);
				net.minecraft.core.BlockPos at = hrEdit;
				if (at != null) {
					run(server, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:air");
				}
				run(server, "kill @e[tag=origin_omtest]", "tick unfreeze");
				if (stClouds != null) {
					mc.options.cloudStatus().set(stClouds);
				}
				if (stHidHud && mc.options.hideGui) {
					mc.options.hideGui = !mc.options.hideGui;
				}
				if (stRenderDistance > 0) {
					mc.options.renderDistance().set(stRenderDistance);
				}
				phase = 68;
				return false;
			}
			default -> {
				return false;
			}
		}
		phase++;
		return true;
	}

	private static void stSnap() {
		stFrames = com.origin.client.client.hud.FrameStats.frames();
		stOutOfGraph = com.origin.client.client.render.ShadowTerrainStats.mainOutOfGraph;
		stReadTree = com.origin.client.client.render.ShadowTerrainStats.mainReadTree;
		stAsync = com.origin.client.client.render.ShadowTerrainStats.mainAsync;
		stShadowWalks = com.origin.client.client.render.ShadowTerrainStats.shadowWalks;
		stShadowNs = com.origin.client.client.render.ShadowTerrainStats.shadowWalkNanos;
	}

	/** Since stSnap(): frames, main-pass list rebuilds (sync walks + reads from a cull tree), async culls, shadow walks. */
	private static String stMeasured() {
		long f = com.origin.client.client.hud.FrameStats.frames() - stFrames;
		long og = com.origin.client.client.render.ShadowTerrainStats.mainOutOfGraph - stOutOfGraph;
		long rt = com.origin.client.client.render.ShadowTerrainStats.mainReadTree - stReadTree;
		long as = com.origin.client.client.render.ShadowTerrainStats.mainAsync - stAsync;
		long sw = com.origin.client.client.render.ShadowTerrainStats.shadowWalks - stShadowWalks;
		long sn = com.origin.client.client.render.ShadowTerrainStats.shadowWalkNanos - stShadowNs;
		return String.format(java.util.Locale.ROOT,
				"frames=%d mainSyncWalks=%d mainListReads=%d mainRebuilds/frame=%.3f asyncCulls=%d shadowWalks=%d shadowWalkMs=%.3f",
				f, og, rt, f == 0 ? 0.0 : (og + rt) / (double) f, as, sw, sw == 0 ? 0.0 : sn / 1e6 / sw);
	}

	// ---- Half-Rate Shadows measurement ----
	private static boolean hrSlide;
	private static double hrDx, hrDz, hrY;
	private static int hrTries;
	private static net.minecraft.core.BlockPos hrEdit;
	private static String hrOffStill, hrOnStill, hrDepthOffOff, hrDepthOffOn, hrOnMove, hrOffMove, hrOnEdit, hrF3;
	private static long hrFrames, hrKept, hrDrawn, hrAlt, hrFirst, hrWorld, hrReload, hrResize, hrDist, hrJump, hrChunks,
			hrClear, hrPack, hrNotReady, hrShadowWalks, hrShadowNs;

	private static void hrSnap() {
		hrFrames = com.origin.client.client.hud.FrameStats.frames();
		hrKept = com.origin.client.client.render.HalfRateShadows.devKept;
		hrDrawn = com.origin.client.client.render.HalfRateShadows.devDrawn;
		hrAlt = com.origin.client.client.render.HalfRateShadows.devAlternate;
		hrFirst = com.origin.client.client.render.HalfRateShadows.devFirst;
		hrWorld = com.origin.client.client.render.HalfRateShadows.devWorld;
		hrReload = com.origin.client.client.render.HalfRateShadows.devReload;
		hrResize = com.origin.client.client.render.HalfRateShadows.devResize;
		hrDist = com.origin.client.client.render.HalfRateShadows.devDistance;
		hrJump = com.origin.client.client.render.HalfRateShadows.devJump;
		hrChunks = com.origin.client.client.render.HalfRateShadows.devChunks;
		hrClear = com.origin.client.client.render.HalfRateShadows.devFullClear;
		hrPack = com.origin.client.client.render.HalfRateShadows.devPack;
		hrNotReady = com.origin.client.client.render.HalfRateShadows.devNotReady;
		hrShadowWalks = com.origin.client.client.render.ShadowTerrainStats.shadowWalks;
		hrShadowNs = com.origin.client.client.render.ShadowTerrainStats.shadowWalkNanos;
	}

	/**
	 * Since hrSnap(): frames, shadow maps kept / drawn by the feature (its counters only move while it is
	 * on), why each draw happened, and the shadow-pass chunk walks that really ran. CPU-side counts only.
	 */
	private static String hrMeasured() {
		long f = com.origin.client.client.hud.FrameStats.frames() - hrFrames;
		long sw = com.origin.client.client.render.ShadowTerrainStats.shadowWalks - hrShadowWalks;
		long sn = com.origin.client.client.render.ShadowTerrainStats.shadowWalkNanos - hrShadowNs;
		return String.format(java.util.Locale.ROOT,
				"frames=%d shadowWalks=%d kept=%d drawn=%d [alternate=%d first=%d world=%d reload=%d resize=%d distance=%d"
						+ " jump=%d chunks=%d fullClear=%d pack=%d notReady=%d] shadowWalkMs=%.3f",
				f, sw,
				com.origin.client.client.render.HalfRateShadows.devKept - hrKept,
				com.origin.client.client.render.HalfRateShadows.devDrawn - hrDrawn,
				com.origin.client.client.render.HalfRateShadows.devAlternate - hrAlt,
				com.origin.client.client.render.HalfRateShadows.devFirst - hrFirst,
				com.origin.client.client.render.HalfRateShadows.devWorld - hrWorld,
				com.origin.client.client.render.HalfRateShadows.devReload - hrReload,
				com.origin.client.client.render.HalfRateShadows.devResize - hrResize,
				com.origin.client.client.render.HalfRateShadows.devDistance - hrDist,
				com.origin.client.client.render.HalfRateShadows.devJump - hrJump,
				com.origin.client.client.render.HalfRateShadows.devChunks - hrChunks,
				com.origin.client.client.render.HalfRateShadows.devFullClear - hrClear,
				com.origin.client.client.render.HalfRateShadows.devPack - hrPack,
				com.origin.client.client.render.HalfRateShadows.devNotReady - hrNotReady,
				sw == 0 ? 0.0 : sn / 1e6 / sw);
	}

	// ---- Off-Map Shadows measurement ----
	private static long omFrames, omWalks, omDrawnS, omOffS, omSeenE, omOffE, omSkipE, omSeenBE, omShadowWalks, omShadowNs,
			omSkipBoxes, omSplitBoxes;
	private static String omOff;
	private static float[] omDepthA, omDepthB;

	/**
	 * Off-Map Shadows test pigs, in front of the player along the world axis nearest the view: 3 at 12
	 * blocks (on the map), 3 at 40 and 3 at 46 (off a 32-block half plane at noon, still inside RD 3).
	 */
	private static void omScene(Minecraft mc, net.minecraft.server.MinecraftServer server) {
		net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
		boolean alongX = Math.abs(look.x) >= Math.abs(look.z);
		int sign = (alongX ? look.x : look.z) >= 0 ? 1 : -1;
		net.minecraft.core.BlockPos p = mc.player.blockPosition();
		server.execute(() -> {
			var src = server.createCommandSourceStack().withSuppressedOutput();
			var level = server.overworld();
			for (int d : new int[]{12, 40, 46}) {
				for (int side = -6; side <= 6; side += 6) {
					int x = p.getX() + (alongX ? sign * d : side);
					int z = p.getZ() + (alongX ? side : sign * d);
					int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
					server.getCommands().performPrefixedCommand(src, "summon minecraft:pig " + x + " " + y + " " + z
							+ " {NoAI:1b,Invulnerable:1b,Silent:1b,Tags:[\"origin_omtest\"]}");
				}
			}
		});
		log("[off-map] scene: 9 pigs at 12/40/46 blocks along " + (sign > 0 ? "+" : "-") + (alongX ? "x" : "z")
				+ " from " + p.toShortString());
	}

	private static void omSnap() {
		omFrames = com.origin.client.client.hud.FrameStats.frames();
		omWalks = com.origin.client.client.render.OffMapShadows.devWalks;
		omDrawnS = com.origin.client.client.render.OffMapShadows.devDrawnS;
		omOffS = com.origin.client.client.render.OffMapShadows.devOffS;
		omSeenE = com.origin.client.client.render.OffMapShadows.devSeenE;
		omOffE = com.origin.client.client.render.OffMapShadows.devOffE;
		omSkipE = com.origin.client.client.render.OffMapShadows.devSkipE;
		omSkipBoxes = com.origin.client.client.render.OffMapShadows.devSkipBoxes;
		omSplitBoxes = com.origin.client.client.render.OffMapShadows.devSplitBoxes;
		omSeenBE = com.origin.client.client.render.ShadowCasterLimit.totalSeenBE;
		omShadowWalks = com.origin.client.client.render.ShadowTerrainStats.shadowWalks;
		omShadowNs = com.origin.client.client.render.ShadowTerrainStats.shadowWalkNanos;
	}

	/** Since omSnap(), per shadow walk / per frame. CPU-side counts and CPU walk time only. */
	private static String omMeasured() {
		long f = com.origin.client.client.hud.FrameStats.frames() - omFrames;
		long w = com.origin.client.client.render.OffMapShadows.devWalks - omWalks;
		long ds = com.origin.client.client.render.OffMapShadows.devDrawnS - omDrawnS;
		long os = com.origin.client.client.render.OffMapShadows.devOffS - omOffS;
		long se = com.origin.client.client.render.OffMapShadows.devSeenE - omSeenE;
		long oe = com.origin.client.client.render.OffMapShadows.devOffE - omOffE;
		long ke = com.origin.client.client.render.OffMapShadows.devSkipE - omSkipE;
		long sb = com.origin.client.client.render.OffMapShadows.devSkipBoxes - omSkipBoxes;
		long sp = com.origin.client.client.render.OffMapShadows.devSplitBoxes - omSplitBoxes;
		long be = com.origin.client.client.render.ShadowCasterLimit.totalSeenBE - omSeenBE;
		long sw = com.origin.client.client.render.ShadowTerrainStats.shadowWalks - omShadowWalks;
		long sn = com.origin.client.client.render.ShadowTerrainStats.shadowWalkNanos - omShadowNs;
		double fw = Math.max(w, 1), ff = Math.max(f, 1);
		return String.format(java.util.Locale.ROOT,
				"frames=%d shadowWalks=%d halfPlane=%.1f sectionsDrawn/walk=%.1f offMapDrawn/walk=%.1f boxesSkipped/walk=%.1f boxesSplit/walk=%.1f"
						+ " entitiesKept/frame=%.2f offMapKept/frame=%.2f skipped/frame=%.2f drawn/frame=%.2f blockEntities/frame=%.2f shadowWalkMs=%.3f",
				f, w, com.origin.client.client.render.OffMapShadows.devHalfPlane(), ds / fw, os / fw, sb / fw, sp / fw,
				se / ff, oe / ff, ke / ff, (se - ke) / ff, be / ff, sw == 0 ? 0.0 : sn / 1e6 / sw);
	}

	/**
	 * Dev only: Iris's shadow depth texture (shadowtex0) read back as floats; null if anything is missing.
	 * PER-VERSION (26.2): ShadowRenderTargets.getDepthTexture() is a blaze3d GpuTexture; its GL name is
	 * GlTexture.glId() (looked up on GlTexture itself, the public class that declares it).
	 */
	private static float[] omReadShadowDepth() {
		try {
			Object pm = Class.forName("net.irisshaders.iris.Iris").getMethod("getPipelineManager").invoke(null);
			Object pipe = pm.getClass().getMethod("getPipelineNullable").invoke(pm);
			java.lang.reflect.Field fr = pipe.getClass().getDeclaredField("shadowRenderer");
			fr.setAccessible(true);
			Object sr = fr.get(pipe);
			java.lang.reflect.Field ft = sr.getClass().getDeclaredField("targets");
			ft.setAccessible(true);
			Object targets = ft.get(sr);
			Object depth = targets.getClass().getMethod("getDepthTexture").invoke(targets);
			int id = (int) Class.forName("com.mojang.blaze3d.opengl.GlTexture").getMethod("glId").invoke(depth);
			int prev = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
			org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, id);
			int w = org.lwjgl.opengl.GL11.glGetTexLevelParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_TEXTURE_WIDTH);
			int h = org.lwjgl.opengl.GL11.glGetTexLevelParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_TEXTURE_HEIGHT);
			// PER-VERSION (26.x): blaze3d's copyTextureToBuffer (every Screenshot.grab) leaves GL_PACK_ROW_LENGTH
			// at the screenshot's width and may leave a pixel-pack buffer bound. A tightly packed w*h read
			// with a stale 1920 row length writes past the array and corrupted the native heap ("double free
			// or corruption", dev-shots 2026-10-20). Read with clean pack state, then put it back.
			int pbo = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER_BINDING);
			int rowLen = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_ROW_LENGTH);
			int skipRows = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_SKIP_ROWS);
			int skipPix = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_SKIP_PIXELS);
			int align = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT);
			org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0);
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ROW_LENGTH, 0);
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_SKIP_ROWS, 0);
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_SKIP_PIXELS, 0);
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT, 4);
			float[] out = w > 0 && h > 0 ? new float[w * h] : null;
			if (out != null) {
				org.lwjgl.opengl.GL11.glGetTexImage(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_DEPTH_COMPONENT,
						org.lwjgl.opengl.GL11.GL_FLOAT, out);
			}
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ROW_LENGTH, rowLen);
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_SKIP_ROWS, skipRows);
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_SKIP_PIXELS, skipPix);
			org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT, align);
			org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, pbo);
			org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, prev);
			return out;
		} catch (Throwable t) {
			log("[off-map] shadow depth readback failed: " + t);
			return null;
		}
	}

	private static String omDepthDiff(float[] a, float[] b) {
		if (a == null || b == null || a.length != b.length) {
			return "n/a";
		}
		int diff = 0, coveredA = 0, coveredB = 0, side = (int) Math.round(Math.sqrt(a.length));
		int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = -1, y1 = -1;
		float maxD = 0f;
		for (int i = 0; i < a.length; i++) {
			if (Float.floatToRawIntBits(a[i]) != Float.floatToRawIntBits(b[i])) {
				diff++;
				int x = i % side, y = i / side;
				x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
				maxD = Math.max(maxD, Math.abs(a[i] - b[i]));
			}
			if (a[i] < 1f) {
				coveredA++;
			}
			if (b[i] < 1f) {
				coveredB++;
			}
		}
		return "texels=" + a.length + " differing=" + diff + " coveredA=" + coveredA + " coveredB=" + coveredB
				+ (diff == 0 ? "" : " bbox=" + x0 + "," + y0 + "-" + x1 + "," + y1 + " maxDepthDelta=" + maxD);
	}

	private static void snapshot() {
		snapFrames = com.origin.client.client.hud.FrameStats.frames();
		snapSeenE = com.origin.client.client.render.ShadowCasterLimit.totalSeenE;
		snapSkipE = com.origin.client.client.render.ShadowCasterLimit.totalSkipE;
		snapSeenBE = com.origin.client.client.render.ShadowCasterLimit.totalSeenBE;
		snapSkipBE = com.origin.client.client.render.ShadowCasterLimit.totalSkipBE;
	}

	/** Per-frame averages since snapshot(): shadow casters Iris asked for, and how many were skipped. */
	private static String measured() {
		long f = Math.max(1, com.origin.client.client.hud.FrameStats.frames() - snapFrames);
		double seenE = (com.origin.client.client.render.ShadowCasterLimit.totalSeenE - snapSeenE) / (double) f;
		double skipE = (com.origin.client.client.render.ShadowCasterLimit.totalSkipE - snapSkipE) / (double) f;
		double seenBE = (com.origin.client.client.render.ShadowCasterLimit.totalSeenBE - snapSeenBE) / (double) f;
		double skipBE = (com.origin.client.client.render.ShadowCasterLimit.totalSkipBE - snapSkipBE) / (double) f;
		return String.format(java.util.Locale.ROOT,
				"frames=%d entities/frame asked=%.1f skipped=%.1f drawn=%.1f | block entities/frame asked=%.1f skipped=%.1f drawn=%.1f",
				f, seenE, skipE, seenE - skipE, seenBE, skipBE, seenBE - skipBE);
	}

	// ---- Origin features in a real world (DevFeatureShots: HUD readouts, Hitbox, Weather, Nametags) ----
	private static int featIdx = -1;

	/** Builds the feature shots' stage and scene (DevFeatureShots.sceneCommands) around the player. */
	private static void featureScene(Minecraft mc) {
		float yaw = mc.player.getYRot();
		double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
		featServer(mc, server -> DevFeatureShots.sceneCommands(px, py, pz, yaw, DevFeatureShots.Dialect.SNBT_NAMES));
	}

	/** One step of the feature shots (per shot: switch on + wait, grab); false once all are taken. */
	private static boolean featureStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		DevFeatureShots.Shot[] shots = DevFeatureShots.Shot.values();
		if (featIdx == -1) {
			mc.player.setXRot(10f);   // a little down: the mobs 6 blocks ahead sit mid-frame, sky still in view
		} else {
			grab(mc, dir, shots[featIdx].file);
		}
		featIdx++;
		if (featIdx >= shots.length) {
			DevFeatureShots.restore();
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			mc.player.setXRot(0f);
			featServer(mc, server -> DevFeatureShots.cleanupCommands(DevFeatureShots.Dialect.SNBT_NAMES));
			log("[dev-shots] feature shots done");
			return false;
		}
		DevFeatureShots.Shot s = shots[featIdx];
		DevFeatureShots.apply(s);
		mc.options.setCameraType(s.thirdPerson ? net.minecraft.client.CameraType.THIRD_PERSON_BACK
				: net.minecraft.client.CameraType.FIRST_PERSON);
		nextAt = System.currentTimeMillis() + s.settleMs;
		return true;
	}

	/** Runs the commands the function builds on the integrated server's thread (feedback suppressed). */
	private static void featServer(Minecraft mc,
			java.util.function.Function<net.minecraft.server.MinecraftServer, java.util.List<String>> build) {
		var server = mc.getSingleplayerServer();
		if (server == null) {
			return;
		}
		server.execute(() -> {
			var src = server.createCommandSourceStack().withSuppressedOutput();
			for (String c : build.apply(server)) {
				server.getCommands().performPrefixedCommand(src, c);
			}
		});
	}

	// ---- Armor Status -> Hotbar Slots, and Broken Shield Tint ----
	/** Each shot's name; armorShieldStep sets a shot up, waits, then grabs it on its next call. */
	private static final String[] AS_SHOTS = {"armorslots_gui4", "armorslots_gui2", "armorslots_cooldowns",
			"armorslots_indicator", "armorslots_lefthanded", "armorslots_one_missing_percent", "armorslots_edit_hud",
			"armorslots_page", "shieldtint_page", "shieldtint_own_first_person", "shieldtint_own_f5",
			"shieldtint_own_back_to_normal", "shieldtint_others", "shieldtint_others_raised_again"};
	private static int asStep = 0;
	private static boolean asSwinging;
	private static int asGuiScale;
	private static boolean asArmorOn, asLimit;
	private static AsPlayer asBroken, asFine;
	private static boolean asLower;

	/** Every client tick while these shots run. */
	private static void asTick(Minecraft mc) {
		if (mc.player == null) {
			return;
		}
		if (asSwinging) {
			mc.player.resetAttackStrengthTicker();   // holds the attack indicator on screen for its shot
		}
		if (asMidSwing) {
			mc.player.swingingArm = net.minecraft.world.InteractionHand.MAIN_HAND;
			mc.player.swinging = true;
			mc.player.swingTime = 2;   // holds the arm half way through its swing
		}
		if (asLower && asBroken != null && asBroken.knockedOut()) {
			asLower = false;
			asBroken.raise(false);   // as the server does in the same tick
			log("[dev-shots] the shield sound marked " + asBroken.getName().getString() + " (the other one: " + asFine.knockedOut() + ")");
		}
	}

	/** One step of these shots; false once every one is taken and everything they changed is put back. */
	/** The player-list shot holds the list open, as if the key were down. */
	static boolean showTabList;

	private static boolean armorShieldStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		if (mc.getOverlay() != null) {
			return true;   // resource packs are reloading: ask again in a second
		}
		if (asStep > 0 && asStep <= AS_SHOTS.length) {
			grab(mc, dir, AS_SHOTS[asStep - 1] + "_1920x1080.png");
		}
		int step = asStep++;
		long wait = 2500;
		switch (step) {
			case 0 -> {
				asGuiScale = mc.options.guiScale().get();
				asArmorOn = Mods.on("armorhud");
				asLimit = Mods.bool(Mods.PERFORMANCE_ID, "limitUnfocusedFps");
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);   // no focused window on Xvfb: the HUD would skip itself
				Mods.setOn("armorhud", true);
				Mods.set("armorhud", "hotbarSlots", true);
				Mods.setOn("shieldtint", true);
				featServer(mc, server -> java.util.List.of(
						"item replace entity @a armor.head with minecraft:diamond_helmet[minecraft:damage=70]",
						"item replace entity @a armor.chest with minecraft:diamond_chestplate[minecraft:damage=150]",
						"item replace entity @a armor.legs with minecraft:diamond_leggings[minecraft:damage=330]",
						"item replace entity @a armor.feet with minecraft:diamond_boots[minecraft:damage=390]"));
				asGui(mc, 4);
			}
			case 1 -> asGui(mc, 2);
			case 2 -> {
				asGui(mc, 4);
				asCooldown(mc, net.minecraft.world.item.Items.ENDER_PEARL, 400);
				asCooldown(mc, net.minecraft.world.item.Items.CHORUS_FRUIT, 300);
			}
			case 3 -> {
				mc.options.attackIndicator().set(net.minecraft.client.AttackIndicatorStatus.HOTBAR);
				asSwinging = true;
			}
			case 4 -> {
				asSwinging = false;
				mc.options.attackIndicator().set(net.minecraft.client.AttackIndicatorStatus.CROSSHAIR);
				mc.options.mainHand().set(net.minecraft.world.entity.HumanoidArm.LEFT);
				mc.options.broadcastOptions();
				oldAnimItems(mc, true, true);
			}
			case 5 -> {
				mc.options.mainHand().set(net.minecraft.world.entity.HumanoidArm.RIGHT);
				mc.options.broadcastOptions();
				oldAnimItems(mc, false, false);
				asCooldown(mc, net.minecraft.world.item.Items.ENDER_PEARL, 0);
				asCooldown(mc, net.minecraft.world.item.Items.CHORUS_FRUIT, 0);
				Mods.set("armorhud", "damageDisplay", "Percent");
				featServer(mc, server -> java.util.List.of("item replace entity @a armor.chest with minecraft:air",
						"item replace entity @a armor.head with minecraft:diamond_helmet"));   // unworn: 100%, no bar
			}
			case 6 -> {
				Mods.set("armorhud", "damageDisplay", "Value");
				mc.setScreen(new com.origin.client.client.hud.HudEditorScreen());
			}
			case 7 -> mc.setScreen(new com.origin.client.client.gui.OriginModMenuScreen(null, "armorhud"));
			case 8 -> mc.setScreen(new com.origin.client.client.gui.OriginModMenuScreen(null, "shieldtint"));
			case 9 -> {
				mc.setScreen(null);
				featServer(mc, server -> java.util.List.of("item replace entity @a weapon.mainhand with minecraft:shield",
						"item replace entity @a weapon.offhand with minecraft:shield[minecraft:base_color=\"blue\","
								+ "minecraft:banner_patterns=[{pattern:\"minecraft:creeper\",color:\"white\"}],minecraft:enchantment_glint_override=true]"));
				asBreakOwn(mc);
			}
			case 10 -> {
				mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
				asBreakOwn(mc);
			}
			case 11 -> wait = 9000;   // longer than the 100 ticks a shield is out for
			case 12 -> {
				mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
				var patterned = mc.player.getOffhandItem().copy();
				oldAnimItems(mc, false, false);
				asBroken = asPlayer(mc, -7101, "Knocked", -1.2, patterned);
				asFine = asPlayer(mc, -7102, "Working", 1.2, patterned.copy());
				asBroken.raise(true);   // blocking when the axe hits; asTick lowers it once the sound has marked it
				asBreakOther(mc, asBroken);
				asLower = true;
			}
			case 13 -> {
				// past the settle time by now: a raised shield means it works again
				asBroken.raise(true);
				log("[dev-shots] raised again " + asBroken.tickCount + " ticks in, using " + asBroken.isUsingItem());
				wait = 1000;
			}
			default -> {
				if (asMatch == 0) {
					mc.level.removeEntity(asBroken.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
					mc.level.removeEntity(asFine.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
					asBroken = asFine = null;
				}
				if (asMatch <= AS_MATCH.length && armorMatchStep(mc, dir)) {
					return true;
				}
				asMatch = AS_MATCH.length + 1;
				if (armorMoveStep(mc, dir)) {
					return true;
				}
				featServer(mc, server -> java.util.List.of("clear @a"));
				Mods.setOn("shieldtint", false);
				Mods.set("armorhud", "hotbarSlots", false);
				Mods.setOn("armorhud", asArmorOn);
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", asLimit);
				asGui(mc, asGuiScale);
				log("[dev-shots] armor slots + shield tint shots done");
				return false;
			}
		}
		nextAt = System.currentTimeMillis() + wait;
		return true;
	}

	/** The strip against the hotbar: {shot, ground, sword in hand, what else}. "before" = the match switched off. */
	private static final String[][] AS_MATCH = {
			{"grass_hand_before", "grass_block", "", "before"}, {"grass_hand", "grass_block", "", ""},
			{"grass_sword_before", "grass_block", "sword", "before"}, {"grass_sword", "grass_block", "sword", ""},
			{"grass_saturation_before", "grass_block", "", "before saturation"}, {"grass_saturation", "grass_block", "", "saturation"},
			{"snow_hand_before", "snow_block", "", "before"}, {"snow_hand", "snow_block", "", ""},
			{"snow_sword_before", "snow_block", "sword", "before"}, {"snow_sword", "snow_block", "sword", ""},
			{"snow_sword_midswing", "snow_block", "sword", "swing"}, {"snow_lefthanded", "snow_block", "sword", "left"},
			{"snow_f5", "snow_block", "sword", "f5"}, {"snow_clear_pack", "snow_block", "", "pack"},
			{"dark_hand_before", "deepslate", "", "before"}, {"dark_hand", "deepslate", "", ""},
			{"dark_sword_before", "deepslate", "sword", "before"}, {"dark_sword", "deepslate", "sword", ""}};
	private static final String CLEAR_PACK = "file/origin-dev-clear-hotbar";
	private static int asMatch;
	private static boolean asMidSwing;

	/** PER-VERSION (1.21.2+): cooldowns are per group, asked for with a stack. 0 ticks takes it off. */
	private static void asCooldown(Minecraft mc, net.minecraft.world.item.Item item, int ticks) {
		var cooldowns = mc.player.getCooldowns();
		var stack = new net.minecraft.world.item.ItemStack(item);
		if (ticks > 0) {
			cooldowns.addCooldown(stack, ticks);
		} else {
			cooldowns.removeCooldown(cooldowns.getCooldownGroup(stack));
		}
	}

	/** One step of the colour shots: only a helmet worn, so three of the strip's cells are empty. False when done. */
	private static boolean armorMatchStep(Minecraft mc, String dir) {
		if (asMatch > 0) {
			grab(mc, dir, "armorslots_match_" + AS_MATCH[asMatch - 1][0] + "_1920x1080.png");
			if (AS_MATCH[asMatch - 1][3].equals("pack")) {
				mc.getResourcePackRepository().removePack(CLEAR_PACK);
				mc.reloadResourcePacks();
			}
		}
		boolean end = asMatch == AS_MATCH.length;
		String[] s = end ? new String[]{"", "grass_block", "", ""} : AS_MATCH[asMatch++];
		com.origin.client.client.hud.ArmorSlotsHud.matchOff = s[3].startsWith("before");
		// the hotbar stands on the graded world, so the strip has to match that
		Mods.set("colorsaturation", "saturation", 1.8);
		Mods.set("colorsaturation", "brightness", 1.25);
		Mods.setOn("colorsaturation", s[3].endsWith("saturation"));
		asMidSwing = s[3].equals("swing");
		mc.options.mainHand().set(s[3].equals("left") ? net.minecraft.world.entity.HumanoidArm.LEFT
				: net.minecraft.world.entity.HumanoidArm.RIGHT);
		mc.options.broadcastOptions();
		mc.options.setCameraType(s[3].equals("f5") ? net.minecraft.client.CameraType.THIRD_PERSON_BACK
				: net.minecraft.client.CameraType.FIRST_PERSON);
		mc.player.setXRot(end ? 0f : 30f);   // flat ground behind the whole bottom row
		oldAnimItems(mc, s[2].equals("sword"), false);
		boolean dark = s[1].equals("deepslate");   // a closed room with no light in it
		featServer(mc, server -> java.util.List.of(
				"item replace entity @a armor.chest with minecraft:air", "item replace entity @a armor.legs with minecraft:air",
				"item replace entity @a armor.feet with minecraft:air",
				"execute at @p run fill ~-9 ~ ~-9 ~9 ~6 ~9 minecraft:air",
				"execute at @p run fill ~-9 ~-1 ~-9 ~9 " + (dark ? "~6 ~9 minecraft:deepslate hollow" : "~-1 ~9 minecraft:" + s[1])));
		if (s[3].equals("pack")) {
			clearHotbarPack(mc);
		}
		nextAt = System.currentTimeMillis() + 2000;
		return !end;
	}

	/** The strip handled in Edit HUD with Cooldowns showing; GUI 3 is 640 wide, GUI 4 only 480. */
	private static final String[] AS_MOVES = {"clicked_then_narrower", "nudged_cooldowns_above", "nudged_then_narrower", "dragged_back_down", "biggest"};
	private static int asMove;

	/** One step of those: even steps open Edit HUD, odd ones use the mouse in it; false when done. */
	private static boolean armorMoveStep(Minecraft mc, String dir) {
		String id = com.origin.client.client.hud.ArmorSlotsHud.ID;
		switch (asMove++) {
			case 0 -> {
				featServer(mc, server -> java.util.List.of("item replace entity @a armor.chest with minecraft:diamond_chestplate[minecraft:damage=150]",
						"item replace entity @a armor.legs with minecraft:diamond_leggings[minecraft:damage=330]"));
				asCooldown(mc, net.minecraft.world.item.Items.ENDER_PEARL, 1200);
				asCooldown(mc, net.minecraft.world.item.Items.CHORUS_FRUIT, 1200);
				asGui(mc, 3);
				mc.setScreen(new com.origin.client.client.hud.HudEditorScreen());
			}
			case 1 -> {
				asDrag(mc, 41, 20, 0, 0);
				asStored("click without moving", id);
				asDrag(mc, 41, 20, 1, 1);
				asStored("1 px jitter", id);
				mc.setScreen(null);
				asGui(mc, 4);
			}
			case 2 -> {
				grab(mc, dir, "armorslots_" + AS_MOVES[0] + "_1920x1080.png");
				asGui(mc, 3);
				mc.setScreen(new com.origin.client.client.hud.HudEditorScreen());
			}
			case 3 -> {
				asDrag(mc, 41, 20, 12, -9);
				asStored("nudged 12 right, 9 up", id);
				mc.setScreen(null);
			}
			case 4 -> {
				grab(mc, dir, "armorslots_" + AS_MOVES[1] + "_1920x1080.png");
				asGui(mc, 4);
			}
			case 5 -> {
				grab(mc, dir, "armorslots_" + AS_MOVES[2] + "_1920x1080.png");
				mc.setScreen(new com.origin.client.client.hud.HudEditorScreen());
			}
			case 6 -> {
				asDrag(mc, 41, 20, 0, 60);
				asStored("dragged to the bottom edge", id);
				mc.setScreen(null);
			}
			case 7 -> {
				grab(mc, dir, "armorslots_" + AS_MOVES[3] + "_1920x1080.png");
				mc.setScreen(new com.origin.client.client.hud.HudEditorScreen());
			}
			case 8 -> {
				// Esc with the resize handle (top right corner) held keeps the size; R resets the spot
				var editor = mc.screen;
				double[] at = asBox(mc);
				editor.mouseClicked(asMouse(at[0] + at[2] + 2, at[1] - 2), false);
				editor.mouseDragged(asMouse(at[0] + at[2] + 32, at[1] - 22), 30, -20);
				editor.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ESCAPE, 0, 0));
				asStored("Esc while resizing", id);
				mc.setScreen(editor);
				try {
					var hovered = editor.getClass().getDeclaredField("hoveredId");   // the mouse isn't ours to move
					hovered.setAccessible(true);
					hovered.set(editor, id);
				} catch (ReflectiveOperationException e) {
					log("[dev-shots] hoveredId: " + e);
				}
				editor.keyPressed(new KeyEvent(GLFW.GLFW_KEY_R, 0, 0));
				asStored("R", id);
				// from the default spot, the handle pulled as far as it goes: the strip must not reach the hotbar
				at = asBox(mc);
				editor.mouseClicked(asMouse(at[0] + at[2] + 2, at[1] - 2), false);
				editor.mouseDragged(asMouse(at[0] + at[2] + 302, at[1] - 202), 300, -200);
				editor.mouseReleased(asMouse(at[0] + at[2] + 302, at[1] - 202));
				asStored("biggest by handle at " + editor.width + " wide, box " + java.util.Arrays.toString(asBox(mc)), id);
				com.origin.client.client.mods.ModsConfigAccess.resetHud(id);
				for (int i = 0; i < 60; i++) {
					editor.mouseScrolled(at[0], at[1], 0, 1);   // hoveredId is still the strip
				}
				asStored("biggest by wheel, box " + java.util.Arrays.toString(asBox(mc)), id);
				mc.setScreen(null);
			}
			case 9 -> {
				grab(mc, dir, "armorslots_" + AS_MOVES[4] + "_1920x1080.png");
				com.origin.client.client.mods.ModsConfigAccess.resetHud(id);
				asCooldown(mc, net.minecraft.world.item.Items.ENDER_PEARL, 0);
				asCooldown(mc, net.minecraft.world.item.Items.CHORUS_FRUIT, 0);
				return false;
			}
			default -> {
				return false;
			}
		}
		nextAt = System.currentTimeMillis() + 2000;
		return true;
	}

	/** The strip's box now: x, y, w, h in GUI px. */
	private static double[] asBox(Minecraft mc) {
		for (var e : com.origin.client.client.hud.HudElements.ALL) {
			if (e.id().equals(com.origin.client.client.hud.ArmorSlotsHud.ID)) {
				var pos = e.pos();
				int[] size = e.measure().apply(mc);
				double w = size[0] * pos.scale, h = size[1] * pos.scale;
				return new double[]{pos.x(mc.screen.width, w), pos.y(mc.screen.height, h), w, h};
			}
		}
		throw new IllegalStateException("no armor strip");
	}

	/** Presses the left button on the strip (px, py from its corner), moves by dx, dy if not 0, and lets go. */
	private static void asDrag(Minecraft mc, double px, double py, double dx, double dy) {
		double[] at = asBox(mc);
		double x = at[0] + px, y = at[1] + py;
		mc.screen.mouseClicked(asMouse(x, y), false);
		if (dx != 0 || dy != 0) {
			mc.screen.mouseDragged(asMouse(x + dx, y + dy), dx, dy);
		}
		mc.screen.mouseReleased(asMouse(x + dx, y + dy));
	}

	/** PER-VERSION (1.21.9+): mouse input comes as an event. */
	private static net.minecraft.client.input.MouseButtonEvent asMouse(double x, double y) {
		return new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(
				com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0));
	}

	/** Logs the strip's stored spot, in memory and in the settings file. */
	private static void asStored(String after, String id) {
		String file;
		try {
			var json = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(net.fabricmc.loader.api.FabricLoader.getInstance()
					.getConfigDir().resolve("originclient-mods.json"))).getAsJsonObject();
			file = json.has("hud") && json.getAsJsonObject("hud").has(id) ? json.getAsJsonObject("hud").get(id).toString() : "none";
		} catch (Exception e) {
			file = e.toString();
		}
		log("[dev-shots] strip after " + after + ": memory "
				+ java.util.Arrays.toString(com.origin.client.client.mods.ModsConfigAccess.hud(id)) + ", file " + file);
	}

	/** Switches on a pack whose hotbar has nothing at all in its first two cells: no copied square may show there. */
	private static void clearHotbarPack(Minecraft mc) {
		try (var img = new com.mojang.blaze3d.platform.NativeImage(182, 22, true)) {
			for (int x = 41; x < 182; x++) {
				for (int y = 0; y < 22; y++) {
					img.setPixelABGR(x, y, (x - 1) % 20 == 0 || y == 0 || y == 21 ? 0xFFFFFFFF : 0xBA201010);
				}
			}
			var root = mc.getResourcePackDirectory().resolve("origin-dev-clear-hotbar");
			var art = root.resolve("assets/minecraft/textures/gui/sprites/hud");
			java.nio.file.Files.createDirectories(art);
			java.nio.file.Files.writeString(root.resolve("pack.mcmeta"), "{\"pack\":{\"min_format\":84,\"max_format\":120,\"description\":\"dev\"}}");
			img.writeToFile(art.resolve("hotbar.png"));
			mc.getResourcePackRepository().reload();
			log("[dev-shots] clear hotbar pack on: " + mc.getResourcePackRepository().addPack(CLEAR_PACK));
			mc.reloadResourcePacks();
		} catch (java.io.IOException e) {
			log("[dev-shots] clear hotbar pack failed: " + e);
		}
	}

	private static void asGui(Minecraft mc, int scale) {
		mc.options.guiScale().set(scale);
		mc.resizeGui();
	}

	/** Breaks the real player's shield the way an axe hit does, on the server. */
	private static void asBreakOwn(Minecraft mc) {
		var server = mc.getSingleplayerServer();
		java.util.UUID id = mc.player.getUUID();
		server.execute(() -> {
			var sp = server.getPlayerList().getPlayer(id);
			var shield = sp.getOffhandItem();
			shield.get(net.minecraft.core.component.DataComponents.BLOCKS_ATTACKS).disable(sp.level(), sp, 5f, shield);
		});
	}

	/** What BlocksAttacks.disable sends everybody when another player's shield is knocked out: its sound, there. */
	private static void asBreakOther(Minecraft mc, AsPlayer p) {
		var server = mc.getSingleplayerServer();
		java.util.UUID id = mc.player.getUUID();
		double x = p.getX(), y = p.getY(), z = p.getZ();
		var sound = p.getMainHandItem().get(net.minecraft.core.component.DataComponents.BLOCKS_ATTACKS).disableSound().get();
		server.execute(() -> server.getPlayerList().getPlayer(id).level().playSound(null, x, y, z, sound,
				net.minecraft.sounds.SoundSource.PLAYERS, 0.8f, 0.8f));
	}

	private static final class AsPlayer extends net.minecraft.client.player.RemotePlayer {
		AsPlayer(net.minecraft.client.multiplayer.ClientLevel level, com.mojang.authlib.GameProfile profile) {
			super(level, profile);
		}

		/** The synced "using an item" flag, as the server sends it when a player raises or lowers a shield. */
		void raise(boolean up) {
			setLivingEntityFlag(1, up);
		}

		boolean knockedOut() {
			return ((com.origin.client.client.mods.ShieldTint.Holder) (Object) this).originclient$shieldBrokenUntil() != 0;
		}
	}

	/** Another player, client side only, 3 blocks ahead, the front of the shield in its right hand to the camera. */
	private static AsPlayer asPlayer(Minecraft mc, int entityId, String name, double side,
			net.minecraft.world.item.ItemStack shield) {
		var p = new AsPlayer(mc.level,
				new com.mojang.authlib.GameProfile(java.util.UUID.nameUUIDFromBytes(name.getBytes()), name));
		double yaw = Math.toRadians(mc.player.getYRot());
		double fx = -Math.sin(yaw), fz = Math.cos(yaw);
		float face = mc.player.getYRot() + 90f;
		p.setId(entityId);
		p.snapTo(mc.player.getX() + fx * 3 - fz * side, mc.player.getY(), mc.player.getZ() + fz * 3 + fx * side, face, 0f);
		p.setYHeadRot(face);
		p.setYBodyRot(face);
		p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, shield);
		mc.level.addEntity(p);
		return p;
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
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		if (fitStep == -1) {
			fitBaseYaw = mc.player.getYRot();
			mc.player.setXRot(0f);
			mc.options.fov().set(30);
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
			Mods.setOn("freelook", true);
			Mods.set("freelook", "toggle", true);
			fitStep = 0;
		} else {
			int done = fitStep - 1;   // the step aimed last tick: grab it now
			boolean wasNoLayer = done == total - 1;
			String[] look = FIT_LOOKS[wasNoLayer ? 0 : done / perLook];
			String view = wasNoLayer ? "side90-nolayer" : (String) FIT_VIEWS[done % perLook][1];
			grab(mc, dir, "fit_" + look[0] + "_" + view + "_1920x1080.png");
		}
		if (fitStep >= total) {
			com.origin.client.client.cosmetics.CosmeticsService.devWear(null);
			com.origin.client.OriginClient.LOGGER.info("[dev-shots] fit shots done");
			OriginFreelookState.active = false;
			showOuterLayer(mc, true);
			mc.options.fov().set(70);
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			return false;
		}
		boolean noLayer = fitStep == total - 1;
		String[] look = FIT_LOOKS[noLayer ? 0 : fitStep / perLook];
		com.origin.client.client.cosmetics.CosmeticsService.devWear(
				new com.origin.client.client.cosmetics.CosmeticsService.Look(null, look[0], look[1], look[2], null));
		showOuterLayer(mc, !noLayer);
		float rel = noLayer ? 90f : (Float) FIT_VIEWS[fitStep % perLook][0];
		OriginFreelookState.cameraYaw = fitBaseYaw + rel;
		OriginFreelookState.cameraPitch = 12f;
		OriginFreelookState.active = true;
		fitStep++;
		nextAt = System.currentTimeMillis() + (noLayer ? 3000 : 1500);   // the layer change goes via the server
		return true;
	}

	/**
	 * Shows / hides the skin's hat + jacket layers, then broadcastOptions tells the server, which
	 * syncs it back. The setter is looked up by name because this module has no member dump to prove
	 * it: 26.2 / 26.3 have Options.setModelPart(PlayerModelPart, boolean), 1.21.1 toggleModelPart.
	 * Dev shots only; if neither is found the no-layer shot just shows the layer.
	 */
	private static void showOuterLayer(Minecraft mc, boolean on) {
		for (String name : new String[] {"setModelPart", "toggleModelPart"}) {
			try {
				var m = mc.options.getClass().getMethod(name, net.minecraft.world.entity.player.PlayerModelPart.class,
						boolean.class);
				m.invoke(mc.options, net.minecraft.world.entity.player.PlayerModelPart.HAT, on);
				m.invoke(mc.options, net.minecraft.world.entity.player.PlayerModelPart.JACKET, on);
				break;
			} catch (ReflectiveOperationException ignored) {
				// try the other name
			}
		}
		mc.options.broadcastOptions();
	}

	private static boolean press(Minecraft mc, String label) {
		for (var child : mc.screen.children()) {
			if (child instanceof AbstractButton b && b.active && label.equals(b.getMessage().getString())) {
				b.onPress(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
				return true;
			}
		}
		return false;
	}

	// ---- In-world smoke step (boot-smoke + the dev-shots design set) ----
	// The screen sets never enter a world, so a mod that boots to the title and then breaks the moment a
	// world loads (HUD, mod menu over a world, Save and Quit) passed every gate. This is the one in-world
	// route both gates share, turned on per module by "inworld": true in src/mods/live-modules.json:
	//   boot-smoke.yml -> smoke.py --inworld DIR -> env ORIGIN_SMOKE_WORLD=DIR (OriginClientMod's end-tick hook)
	//   dev-shots.yml design set -> env ORIGIN_INWORLD=1 (OriginDevShots.finish hands over to it)
	// Steps, each with a deadline: make (or reopen) a flat test world straight through WorldOpenFlows, wait
	// until Origin's HUD has really drawn (HudElements.passes climbing), shoot it, open the Mod Menu over the
	// world, shoot it, Save and Quit back to the title. One verdict line, gated by smoke.py and check_shots.py:
	//   [origin-smoke] in-world: PASS      or      [origin-smoke] in-world: FAIL <reason>
	// A throw or a missed deadline is a FAIL, never a hang. It always ends with onEnd + mc.stop().
	// PER-VERSION (26.1, javap): screens via mc.screen / mc.setScreen; LevelSettings takes a
	// DifficultySettings record and no GameRules (26.x); the flat preset through HolderLookup.Provider
	// lookupOrThrow/getOrThrow; Save and Quit is vanilla's own Minecraft.disconnectFromWorld (what
	// PauseScreen's button calls: level disconnect, saving screen for the local server, then the title).
	static final String SMOKE_WORLD = "origin-smoke";
	private static final long IW_LOAD_MS = 240_000, IW_QUIT_MS = 90_000;
	private static int iw = 0;
	private static long iwAt = 0, iwFrom = 0, iwHudFrom = -1, iwHudAt = 0;
	private static Boolean iwLimitUnfocused;
	private static boolean iwDone;

	/** The title vanilla's updateTitle() would give the window now, through WindowTitleMixin on
	 *  createTitle (G121-12): "Origin <version> - <player> - Singleplayer" proves the hook applied.
	 *  Read by reflection (26.x is unobfuscated); dev-only, never fails the step. */
	private static String windowTitle(Minecraft mc) {
		try {
			java.lang.reflect.Method m = Minecraft.class.getDeclaredMethod("createTitle");
			m.setAccessible(true);
			return "\"" + m.invoke(mc) + "\"";
		} catch (Throwable t) {
			return "unreadable (" + t + ")";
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
			// 26.x Screenshot.grab writes a timestamped PNG on a worker thread: no step moves on (or quits)
			// until the last capture is on disk under its shot name (finishGrab), or smoke.py finds it missing.
			if (pending != null && !finishGrab(dir)) {
				iwAt = now + 100;
				return;
			}
			var screen = mc.screen;
			switch (iw) {
				case 0 -> {
					log("[origin-smoke] in-world: starting (" + (mc.getLevelSource().levelExists(SMOKE_WORLD) ? "reopening" : "creating")
							+ " flat world '" + SMOKE_WORLD + "')");
					// Xvfb has no window manager, so the window is never "active": with Limit Unfocused FPS on,
					// Origin's HUD skips itself (FrameWatch.idle). Off for the step, restored at the end.
					iwLimitUnfocused = Mods.bool(Mods.PERFORMANCE_ID, "limitUnfocusedFps");
					Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);
					if (mc.getWindow().getWidth() < 1280) {
						mc.getWindow().setWindowed(1280, 720);   // boot-smoke's 854x480 default is too small to read
					}
					var flows = mc.createWorldOpenFlows();
					if (mc.getLevelSource().levelExists(SMOKE_WORLD)) {
						flows.openWorld(SMOKE_WORLD, () -> mc.setScreen(new TitleScreen()));
					} else {
						var settings = new net.minecraft.world.level.LevelSettings("Origin Smoke",
								net.minecraft.world.level.GameType.SURVIVAL,
								new net.minecraft.world.level.LevelSettings.DifficultySettings(net.minecraft.world.Difficulty.PEACEFUL, false, false),
								true, net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
						var options = new net.minecraft.world.level.levelgen.WorldOptions(20261027L, false, false);
						flows.createFreshLevel(SMOKE_WORLD, settings, options, ra -> ra
								.lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET)
								.getOrThrow(net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT)
								.value().createWorldDimensions(), new TitleScreen());
					}
					iw = 1;
					iwFrom = now;
				}
				case 1 -> {
					if (iwBench) {
						if (OriginScreenBench.worldStep(mc)) {
							grab(mc, dir, "inworld_hud_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
							iwBench = false;
							iw = 4;   // Save and Quit
							iwAt = now + 1500;
						}
						return;
					}
					if (now - iwFrom > IW_LOAD_MS) {
						inWorldEnd(mc, false, "world not playable after " + IW_LOAD_MS / 1000 + " s (screen: "
								+ (screen == null ? "none" : screen.getClass().getSimpleName()) + ", player: "
								+ (mc.player != null) + ", HUD passes: " + com.origin.client.client.hud.HudElements.passes + ")", onEnd);
						return;
					}
					if (screen instanceof PauseScreen) {
						mc.setScreen(null);   // lost focus under Xvfb
					}
					if (mc.level == null || mc.player == null || screen != null) {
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
					grab(mc, dir, "inworld_hud_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					log("[origin-smoke] in-world: HUD up (" + passes + " HUD passes)");
					log("[origin-smoke] in-world: window title " + windowTitle(mc));
					// Every hook class is loaded by now (the arm, camera, keys, the entity renderers
					// and the item render state); a hook that silently didn't apply fails the step here.
					String oldAnimMissing = com.origin.client.client.mods.OldAnimations.missingHooks();
					if (!oldAnimMissing.isEmpty()) {
						inWorldEnd(mc, false, "1.7 Animations hooks not applied: " + oldAnimMissing, onEnd);
						return;
					}
					log("[origin-smoke] in-world: 1.7 Animations hooks applied ("
							+ com.origin.client.client.mods.OldAnimations.HOOKS.length + ")");
					// 1.7 Animations shots: sword + shield given on the integrated server (the
					// inventory syncs back like a real server's), the mod switched on for the shots.
					Mods.setOn(com.origin.client.client.mods.OldAnimations.MOD, true);
					oldAnimItems(mc, true, true);
					iw = 10;
					iwAt = now + 2000;
				}
				case 10 -> {
					grab(mc, dir, "inworld_oldanim_idle_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					mc.options.keyUse.setDown(true);   // the real use path: sword passes, the off-hand shield raises
					iw = 11;
					iwAt = now + 1200;
				}
				case 11 -> {
					// Shields stay vanilla with the mod on (Will, 2026-11-02): the off-hand shield is
					// really raised and the sword block didn't take over. Anything else fails the step.
					boolean shieldNormal = mc.player != null && mc.player.isUsingItem()
							&& mc.player.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND
							&& com.origin.client.client.mods.OldAnimations.isShield(mc.player.getUseItem())
							&& !com.origin.client.client.mods.OldAnimations.swordBlocking(mc.player);
					grab(mc, dir, "inworld_oldanim_shield_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					mc.options.keyUse.setDown(false);
					if (!shieldNormal) {
						inWorldEnd(mc, false, "1.7 Animations: the shield did not raise normally", onEnd);
						return;
					}
					log("[origin-smoke] in-world: 1.7 Animations shield raised normally");
					oldAnimItems(mc, true, false);
					iw = 13;
					iwAt = now + 1000;
				}
				case 13 -> {
					mc.options.keyUse.setDown(true);   // sword alone: the looks-only 1.7 sword block
					iw = 14;
					iwAt = now + 1200;
				}
				case 14 -> {
					log("[origin-smoke] in-world: 1.7 Animations sword block " + (mc.player != null
							&& com.origin.client.client.mods.OldAnimations.swordBlocking(mc.player) ? "raised" : "NOT raised"));
					grab(mc, dir, "inworld_oldanim_block_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					mc.options.keyUse.setDown(false);
					oldAnimItems(mc, false, false);
					mc.setScreen(new com.origin.client.client.gui.OriginModMenuScreen(null,
							com.origin.client.client.mods.OldAnimations.MOD));
					iw = 12;
					iwAt = now + 2500;
				}
				case 12 -> {
					grab(mc, dir, "inworld_oldanim_page_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					Mods.setOn(com.origin.client.client.mods.OldAnimations.MOD, false);
					mc.setScreen(null);
					iw = 2;
					iwAt = now + 1000;
				}
				case 2 -> {
					mc.setScreen(new com.origin.client.client.gui.OriginModMenuScreen());
					iw = 3;
					iwAt = now + 2500;
				}
				case 3 -> {
					if (!(screen instanceof com.origin.client.client.gui.OriginModMenuScreen)) {
						inWorldEnd(mc, false, "mod menu did not open over the world (screen: "
								+ (screen == null ? "none" : screen.getClass().getSimpleName()) + ")", onEnd);
						return;
					}
					grab(mc, dir, "inworld_modmenu_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					log("[origin-smoke] in-world: mod menu open");
					iw = 4;
					iwAt = now + 1500;
				}
				case 4 -> {
					// Vanilla's Save and Quit (PauseScreen's button -> disconnectFromWorld), which ends on the title.
					mc.setScreen(null);
					mc.disconnectFromWorld(net.minecraft.client.multiplayer.ClientLevel.DEFAULT_QUIT_MESSAGE);
					iw = 5;
					iwFrom = now;
				}
				case 5 -> {
					if (mc.level == null && mc.getSingleplayerServer() == null && screen instanceof TitleScreen) {
						log("[origin-smoke] in-world: quit clean (saved, back on the title)");
						inWorldEnd(mc, true, "", onEnd);
						return;
					}
					if (now - iwFrom > IW_QUIT_MS) {
						inWorldEnd(mc, false, "Save and Quit did not reach the title in " + IW_QUIT_MS / 1000 + " s", onEnd);
						return;
					}
					iwAt = now + 250;
				}
				default -> {
				}
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.error("[origin-smoke] in-world step {} threw", iw, t);
			inWorldEnd(mc, false, "step " + iw + " threw " + t, onEnd);
		}
	}

	/** Sword in the main hand and a shield in the off hand (each or both cleared), set on the integrated server. */
	private static void oldAnimItems(Minecraft mc, boolean sword, boolean shield) {
		var server = mc.getSingleplayerServer();
		if (server == null || mc.player == null) {
			return;
		}
		java.util.UUID id = mc.player.getUUID();
		server.execute(() -> {
			var sp = server.getPlayerList().getPlayer(id);
			if (sp != null) {
				sp.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, sword
						? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_SWORD)
						: net.minecraft.world.item.ItemStack.EMPTY);
				sp.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, shield
						? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD)
						: net.minecraft.world.item.ItemStack.EMPTY);
			}
		});
	}

	private static void inWorldEnd(Minecraft mc, boolean pass, String reason, Runnable onEnd) {
		iwDone = true;
		try {
			if (iwLimitUnfocused != null) {
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", iwLimitUnfocused);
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
			mc.stop();
		}
	}

	private static void grab(Minecraft mc, String dir, String name) {
		before = pngsIn(dir);
		renameTries = 0;
		pending = name;
		Screenshot.grab(new File(dir), mc.getMainRenderTarget(), c -> {
		});
	}

	/** The PNGs in {@code dir}/screenshots (the world set passes OriginDevShots' DIR; boot-smoke's in-world step its own dir). */
	private static Set<String> pngsIn(String dir) {
		Set<String> out = new HashSet<>();
		String[] names = new File(dir, "screenshots").list();
		if (names != null) {
			for (String n : names) {
				if (n.endsWith(".png")) {
					out.add(n);
				}
			}
		}
		return out;
	}

	/** Renames the pending capture's new PNG to its shot name; false while it isn't written yet. */
	private static boolean finishGrab(String dir) throws java.io.IOException {
		String fresh = null;
		for (String n : pngsIn(dir)) {
			if (!before.contains(n)) {
				fresh = n;
			}
		}
		if (fresh == null && renameTries++ < 20) {
			return false;
		}
		String name = pending;
		pending = null;
		if (fresh == null) {
			com.origin.client.OriginClient.LOGGER.warn("[dev-shots] no screenshot appeared for {}", name);
			return true;
		}
		File shots = new File(dir, "screenshots");
		Files.move(new File(shots, fresh).toPath(), new File(shots, name).toPath(), StandardCopyOption.REPLACE_EXISTING);
		com.origin.client.OriginClient.LOGGER.info("[dev-shots] captured {}", name);
		return true;
	}

	private static void log(String msg) {
		com.origin.client.OriginClient.LOGGER.info(msg);
	}
}
