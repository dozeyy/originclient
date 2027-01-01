package com.origin.client.client;

import com.origin.client.client.mods.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.resources.language.I18n;

import java.io.File;

/**
 * DEV-ONLY in-world captures for dev-shots.yml (ORIGIN_SHOTS_SET=world): the
 * design set never enters a world, so world-render bugs (Color Saturation's
 * black world / white vignette, 2026-10-12) were invisible to it. This walks
 * the game's own screens -- Select World -> "Create New World" -> "Create New
 * World" -- by pressing the buttons by their translated label (the same keys
 * on every version), waits for the world to draw, then captures it with Color
 * Saturation off and on, then your player in third person wearing head, face
 * and back items from every side (with and without the skin's outer layer:
 * the cosmetics fit over it), the pause menu, the Cosmetics window and a demo
 * party (Party HUD, markers, a ping), and quits.
 * With a shader pack active it first measures the shader speed-ups on a fixed
 * test scene (shadowLimitStep, smartTerrainStep).
 *
 * 1.16.5: no Window.setWindowed (GLFW sets the size, then resizeDisplay), the
 * 6-arg Screenshot.grab that still takes the framebuffer size, and Java 8 (no
 * var / pattern-matching instanceof).
 */
final class OriginDevWorld {
	private OriginDevWorld() {
	}

	private static int phase = 0;
	private static long nextAt = 0;
	private static long loadedAt = 0;

	static void tick(Minecraft mc, String dir) {
		long now = System.currentTimeMillis();
		if (terrainSpin && mc.player != null) {
			// "Moving camera" window: turn 3 degrees every client tick.
			mc.player.yRot += 3f;
		}
		if (hrSlide && mc.player != null) {
			// Half-Rate Shadows "moving camera" window: slide sideways 0.1 block every client tick, height fixed.
			mc.player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
			mc.player.setPos(mc.player.getX() + hrDx, hrY, mc.player.getZ() + hrDz);
		}
		DevArmorShots.tick(mc);
		if (now < nextAt) {
			return;
		}
		nextAt = now + 1000;
		try {
			if (phase == 0) {
				// Title is up (OriginDevShots waited for it): open Select World.
				org.lwjgl.glfw.GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1920, 1080);
				mc.resizeDisplay();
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
				// With a shader pack on (dev-shots shaderpack=true), measure the shader speed-ups first.
				phase = com.origin.client.client.shaders.IrisBridge.currentPack() != null ? 40 : 70;
				return;
			}
			if (phase >= 40 && phase < 70) {
				if (phase < 45 ? shadowLimitStep(mc, dir) : smartTerrainStep(mc, dir)) {
					return;
				}
				phase = 70;
				return;
			}
			if (phase == 70) {
				// Armor Status' hotbar slots and Broken Shield Tint
				long wait = DevArmorShots.step(mc, dir);
				if (wait >= 0) {
					nextAt = System.currentTimeMillis() + wait;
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
				mc.setScreen(new PauseScreen(true));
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
				// Friends & Party: a demo party standing in front of the camera, with a ping
				mc.setScreen(null);
				com.origin.client.client.social.SocialDemo.install(true);
				phase = 6;
				nextAt = now + 2500;
				return;
			}
			if (phase == 6) {
				if (mc.screen instanceof PauseScreen) {
					mc.setScreen(null);
				}
				grab(mc, dir, "party_world_1920x1080.png");
				fillTabList(mc);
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
				// More pack presets than the row holds: arrows page through them
				for (String p : new String[]{"Bedwars", "Skywars", "Building", "Survival", "Crystal PvP", "Low fire",
						"Screenshots", "Faithful and friends", "Recording", "Night", "UHC", "The old favourites"}) {
					com.origin.client.client.packs.PackHub.index().savePreset(p, java.util.Collections.emptyList());
				}
				// the presets row needs Minecraft's pack screen behind it
				mc.setScreen(new com.origin.client.client.packs.ResourcePackHubScreen(
						new net.minecraft.client.gui.screens.packs.PackSelectionScreen(null, mc.getResourcePackRepository(), r -> { },
								mc.getResourcePackDirectory(), new net.minecraft.network.chat.TextComponent("Resource Packs"))).devTab("installed"));
				phase = 92;
				nextAt = now + 4000;
				return;
			}
			if (phase == 92) {
				grab(mc, dir, "pack_presets_1920x1080.png");
				// Live covers: the WebP decoder is set up off the render thread (gui/WebPImages)
				mc.setScreen(new com.origin.client.client.packs.ResourcePackHubScreen(null).devTab("browse"));
				phase = 93;
				nextAt = now + 9000;
				return;
			}
			if (phase == 93) {
				grab(mc, dir, "pack_browse_1920x1080.png");
				mc.setScreen(new com.origin.client.client.shaders.ShaderBrowserScreen(null));
				phase = 94;
				nextAt = now + 9000;
				return;
			}
			if (phase == 94) {
				grab(mc, dir, "shader_browser_1920x1080.png");
				com.origin.client.OriginClient.LOGGER.info("[dev-shots] done — world set in {}", dir);
				phase = 7;
				mc.stop();
			}
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("[dev-shots] world step {} failed", phase, t);
			phase = 7;
			mc.stop();
		}
	}

	/** The world set's player-list shot holds the list open, as if the key were down. */
	static boolean showTabList;

	/** A big server's player list: 70 players with long ranked names must stay inside the screen. */
	@SuppressWarnings("unchecked")
	private static void fillTabList(Minecraft mc) throws Exception {
		java.util.Map<java.util.UUID, net.minecraft.client.multiplayer.PlayerInfo> players = null;
		for (java.lang.reflect.Field f : net.minecraft.client.multiplayer.ClientPacketListener.class.getDeclaredFields()) {
			f.setAccessible(true);   // by what it holds: its name differs between the dev and the real game
			Object o = java.lang.reflect.Modifier.isStatic(f.getModifiers()) ? null : f.get(mc.getConnection());
			if (o instanceof java.util.Map && !((java.util.Map<?, ?>) o).isEmpty()
					&& ((java.util.Map<?, ?>) o).values().iterator().next() instanceof net.minecraft.client.multiplayer.PlayerInfo) {
				players = (java.util.Map<java.util.UUID, net.minecraft.client.multiplayer.PlayerInfo>) o;
			}
		}
		for (int i = players.size(); i < 70; i++) {
			com.mojang.authlib.GameProfile profile = new com.mojang.authlib.GameProfile(
					java.util.UUID.nameUUIDFromBytes(("dev" + i).getBytes()), "LongPlayerName" + (10 + i));
			net.minecraft.client.multiplayer.PlayerInfo p = new net.minecraft.client.multiplayer.PlayerInfo(new net.minecraft.network.protocol.game.ClientboundPlayerInfoPacket().new PlayerUpdate(profile, 50, net.minecraft.world.level.GameType.SURVIVAL, null));
			p.setTabListDisplayName(new net.minecraft.network.chat.TextComponent(i % 3 == 0 ? "[MVP++] " : "")
					.withStyle(net.minecraft.ChatFormatting.GOLD).append(profile.getName()));
			players.put(profile.getId(), p);
		}
		showTabList = true;
	}

	// ---- Limit Far Shadows measurement (only with a shader pack active) ----
	// A fixed test scene -- 8 still pigs and 8 chests on each ring at 8/24/40/56/72 blocks --
	// then the shadow-pass caster counts per frame with the limit OFF, and ON at 32 blocks.
	// These are CPU-side counts of what Iris asked to draw into the shadow map; no timings.
	private static final int[] RINGS = {8, 24, 40, 56, 72};
	private static long snapFrames, snapSeenE, snapSkipE, snapSeenBE, snapSkipBE;
	private static String offResult;

	private static boolean shadowLimitStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		if (phase == 40) {
			net.minecraft.client.server.IntegratedServer server = mc.getSingleplayerServer();
			if (server == null || mc.player == null) {
				return false;
			}
			net.minecraft.core.BlockPos p = mc.player.blockPosition();
			server.execute(() -> {
				net.minecraft.commands.CommandSourceStack src = server.createCommandSourceStack().withSuppressedOutput();
				for (int r : RINGS) {
					for (int i = 0; i < 8; i++) {
						double a = Math.PI * 2 * i / 8;
						int x = p.getX() + (int) Math.round(Math.cos(a) * r);
						int z = p.getZ() + (int) Math.round(Math.sin(a) * r);
						server.getCommands().performCommand(src, "setblock " + x + " " + (p.getY() + 1) + " " + z + " minecraft:chest");
						server.getCommands().performCommand(src, "summon minecraft:pig " + x + " " + (p.getY() + 3) + " " + z
								+ " {NoAI:1b,Invulnerable:1b,Silent:1b,Tags:[\"origin_shadowtest\"]}");
					}
				}
			});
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
			Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.ShadowCasterLimit.KEY_ON, false);
			net.minecraft.client.server.IntegratedServer server = mc.getSingleplayerServer();
			if (server != null) {
				server.execute(() -> server.getCommands().performCommand(
						server.createCommandSourceStack().withSuppressedOutput(), "kill @e[tag=origin_shadowtest]"));
			}
			phase = 45;   // next: the frozen scene (main vs shadow walks, then Off-Map and Half-Rate)
			return true;
		}
		return false;
	}

	// ---- Frozen scene: Smart Terrain baseline, Off-Map Shadows, Half-Rate Shadows (shader pack only) ----
	// Time and weather frozen, clouds off, HUD hidden, 3-chunk view. This version has no "tick freeze"
	// (1.20.3+), so the test pigs are NoAI instead. Smart Terrain Updates is not offered here (Sodium 0.2
	// already skips the main chunk walk while nothing moves): the first two windows only log main vs shadow
	// walks standing still and turning, the measured proof of that.
	private static boolean terrainSpin;
	private static long stFrames, stWalks, stMainNs, stShadowWalks, stShadowNs;
	private static net.minecraft.client.CloudStatus stClouds;
	private static int stRenderDistance = -1;
	private static String stOffStill;

	private static boolean smartTerrainStep(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		net.minecraft.client.server.IntegratedServer server = mc.getSingleplayerServer();
		if (server == null || mc.player == null) {
			return false;
		}
		switch (phase) {
			case 45: {
				server.execute(() -> {
					net.minecraft.commands.CommandSourceStack src = server.createCommandSourceStack().withSuppressedOutput();
					for (String c : new String[]{"gamerule doDaylightCycle false", "gamerule doWeatherCycle false",
							"gamerule doMobSpawning false", "time set 6000", "weather clear"}) {
						server.getCommands().performCommand(src, c);
					}
				});
				// Before 1.19: plain Options fields (no OptionInstance); render distance needs needsUpdate().
				stClouds = mc.options.renderClouds;
				mc.options.renderClouds = net.minecraft.client.CloudStatus.OFF;
				mc.options.hideGui = true;
				mc.player.xRot = 25f;
				// CI renders at a few fps, so a 12-chunk world is still loading and lighting minutes in.
				// A 3-chunk view settles.
				stRenderDistance = mc.options.renderDistance;
				mc.options.renderDistance = 3;
				mc.levelRenderer.needsUpdate();
				nextAt = System.currentTimeMillis() + 25000;
			}
			break;
			case 46: {
				grab(mc, dir, "terrain_off_a_1920x1080.png");
				stSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			break;
			case 47: {
				stOffStill = stMeasured();
				terrainSpin = true;
				stSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			break;
			case 48: {
				String offMove = stMeasured();
				terrainSpin = false;
				log("[smart-terrain] not offered on this version; Sodium 0.2 baseline OFF still: " + stOffStill);
				log("[smart-terrain] not offered on this version; Sodium 0.2 baseline OFF turning: " + offMove);
				omScene(mc, server);
				phase = 52;   // -> 53 below
				nextAt = System.currentTimeMillis() + 6000;   // let the client receive the test pigs
			}
			break;
			// ---- Off-Map Shadows (same frozen scene): shadow-pass sections/entities OFF vs ON, plus a
			// readback of Iris's shadow depth texture so the shadow map itself is compared texel by texel.
			case 53: {
				omSnap();
				omDepthA = omReadShadowDepth();
				grab(mc, dir, "offmap_off_a_1920x1080.png");
				nextAt = System.currentTimeMillis() + 4000;
			}
			break;
			case 54: {
				omOff = omMeasured();
				omDepthB = omReadShadowDepth();
				grab(mc, dir, "offmap_off_b_1920x1080.png");
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.OffMapShadows.KEY_ON, true);
				nextAt = System.currentTimeMillis() + 2000;
			}
			break;
			case 55: {
				omSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			break;
			case 56: {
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
				server.execute(() -> server.getCommands().performCommand(
						server.createCommandSourceStack().withSuppressedOutput(), "gamemode creative @a"));
				nextAt = System.currentTimeMillis() + 3000;
			}
			break;
			// ---- Half-Rate Shadows (same frozen scene, pigs kept as shadow casters): shadow maps kept vs
			// drawn OFF vs ON, the shadow depth texture after a KEPT frame vs OFF, a slow sideways slide
			// (kept/drawn + the swim check), then a block edit and a teleport must each force a redraw.
			case 57: {
				hrSnap();
				omDepthA = omReadShadowDepth();
				grab(mc, dir, "halfrate_off_a_1920x1080.png");
				nextAt = System.currentTimeMillis() + 4000;
			}
			break;
			case 58: {
				hrOffStill = hrMeasured();
				omDepthB = omReadShadowDepth();
				grab(mc, dir, "halfrate_off_b_1920x1080.png");
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.HalfRateShadows.KEY_ON, true);
				nextAt = System.currentTimeMillis() + 2000;
			}
			break;
			case 59: {
				hrSnap();
				nextAt = System.currentTimeMillis() + 4000;
			}
			break;
			case 60: {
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
				double yaw = Math.toRadians(mc.player.yRot);
				hrDx = Math.cos(yaw) * 0.1;
				hrDz = Math.sin(yaw) * 0.1;
				hrY = mc.player.getY();
				mc.player.abilities.flying = true;
				com.origin.client.client.render.HalfRateShadows.devMaxErrFixed = 0;
				com.origin.client.client.render.HalfRateShadows.devMaxErrFresh = 0;
				com.origin.client.client.render.HalfRateShadows.devSwimSamples = 0;
				hrSlide = true;
				hrSnap();
				nextAt = System.currentTimeMillis() + 5000;
			}
			break;
			case 61: {
				grab(mc, dir, "halfrate_on_move_1920x1080.png");
				nextAt = System.currentTimeMillis() + 3000;
			}
			break;
			case 62: {
				hrOnMove = hrMeasured() + String.format(java.util.Locale.ROOT, " swimSamples=%d swimErrWithFix=%.5f swimErrWithoutFix=%.5f",
						com.origin.client.client.render.HalfRateShadows.devSwimSamples,
						com.origin.client.client.render.HalfRateShadows.devMaxErrFixed,
						com.origin.client.client.render.HalfRateShadows.devMaxErrFresh);
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.HalfRateShadows.KEY_ON, false);
				hrSnap();
				nextAt = System.currentTimeMillis() + 2000;
			}
			break;
			case 63: {
				grab(mc, dir, "halfrate_off_move_1920x1080.png");
				nextAt = System.currentTimeMillis() + 3000;
			}
			break;
			case 64: {
				hrOffMove = hrMeasured();
				hrSlide = false;
				Mods.set(Mods.PERFORMANCE_ID, com.origin.client.client.render.HalfRateShadows.KEY_ON, true);
				nextAt = System.currentTimeMillis() + 5000;   // settle after the slide's chunk loads
			}
			break;
			case 65: {
				// Block edit: a gold block 4 blocks along the view; the redraws it forces count as "chunks".
				hrSnap();
				net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
				hrEdit = new net.minecraft.core.BlockPos(mc.player.getEyePosition(1f).add(look.scale(4)));   // no BlockPos.containing before 1.19.4
				net.minecraft.core.BlockPos at = hrEdit;
				server.execute(() -> server.getCommands().performCommand(server.createCommandSourceStack().withSuppressedOutput(),
						"setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:gold_block"));
				nextAt = System.currentTimeMillis() + 3000;
			}
			break;
			case 66: {
				hrOnEdit = hrMeasured();
				grab(mc, dir, "halfrate_on_edit_1920x1080.png");
				// Teleport 20 blocks sideways (client-side move, like a /tp landing): must count as a jump.
				hrSnap();
				mc.player.setPos(mc.player.getX() + hrDx * 200, hrY, mc.player.getZ() + hrDz * 200);
				nextAt = System.currentTimeMillis() + 3000;
			}
			break;
			case 67: {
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
				server.execute(() -> {
					net.minecraft.commands.CommandSourceStack src = server.createCommandSourceStack().withSuppressedOutput();
					if (at != null) {
						server.getCommands().performCommand(src, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " minecraft:air");
					}
					server.getCommands().performCommand(src, "kill @e[tag=origin_omtest]");
				});
				if (stClouds != null) {
					mc.options.renderClouds = stClouds;
				}
				mc.options.hideGui = false;
				if (stRenderDistance > 0) {
					mc.options.renderDistance = stRenderDistance;
					mc.levelRenderer.needsUpdate();
				}
				phase = 68;
				return false;
			}
			default: {
				return false;
			}
		}
		phase++;
		return true;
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
		hrShadowWalks = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks;
		hrShadowNs = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos;
	}

	/**
	 * Since hrSnap(): frames, shadow maps kept / drawn by the feature (its counters only move while it is
	 * on), why each draw happened, and the shadow-pass chunk walks that really ran (one per real shadow
	 * draw, whatever the toggle). CPU-side counts only.
	 */
	private static String hrMeasured() {
		long f = com.origin.client.client.hud.FrameStats.frames() - hrFrames;
		long sw = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks - hrShadowWalks;
		long sn = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos - hrShadowNs;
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

	private static long omFrames, omWalks, omDrawnS, omOffS, omSeenE, omOffE, omSkipE, omSeenBE, omShadowWalks, omShadowNs;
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
			net.minecraft.commands.CommandSourceStack src = server.createCommandSourceStack().withSuppressedOutput();
			net.minecraft.server.level.ServerLevel level = server.overworld();
			for (int d : new int[]{12, 40, 46}) {
				for (int side = -6; side <= 6; side += 6) {
					int x = p.getX() + (alongX ? sign * d : side);
					int z = p.getZ() + (alongX ? side : sign * d);
					int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
					server.getCommands().performCommand(src, "summon minecraft:pig " + x + " " + y + " " + z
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
		omSeenBE = com.origin.client.client.render.ShadowCasterLimit.totalSeenBE;
		omShadowWalks = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks;
		omShadowNs = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos;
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
		long be = com.origin.client.client.render.ShadowCasterLimit.totalSeenBE - omSeenBE;
		long sw = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks - omShadowWalks;
		long sn = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos - omShadowNs;
		double fw = Math.max(w, 1), ff = Math.max(f, 1);
		return String.format(java.util.Locale.ROOT,
				"frames=%d shadowWalks=%d halfPlane=%.1f sectionsDrawn/walk=%.1f offMapDrawn/walk=%.1f"
						+ " entitiesKept/frame=%.2f offMapKept/frame=%.2f skipped/frame=%.2f drawn/frame=%.2f blockEntities/frame=%.2f shadowWalkMs=%.3f",
				f, w, com.origin.client.client.render.OffMapShadows.devHalfPlane(), ds / fw, os / fw,
				se / ff, oe / ff, ke / ff, (se - ke) / ff, be / ff, sw == 0 ? 0.0 : sn / 1e6 / sw);
	}

	/** Dev only: Iris's shadow depth texture (shadowtex0) read back as floats; null if anything is missing. */
	private static float[] omReadShadowDepth() {
		try {
			// net.coderbot Iris 1.4.5 (javap 2026-10-20): Iris.getPipelineManager().getPipelineNullable() is the
			// DeferredWorldRenderingPipeline; its shadowRenderer holds the ShadowRenderTargets in "targets".
			Object pm = Class.forName("net.coderbot.iris.Iris").getMethod("getPipelineManager").invoke(null);
			Object pipe = pm.getClass().getMethod("getPipelineNullable").invoke(pm);
			java.lang.reflect.Field fr = pipe.getClass().getDeclaredField("shadowRenderer");
			fr.setAccessible(true);
			Object sr = fr.get(pipe);
			java.lang.reflect.Field ft = sr.getClass().getDeclaredField("targets");
			ft.setAccessible(true);
			Object targets = ft.get(sr);
			java.lang.reflect.Method md = targets.getClass().getMethod("getDepthTexture");
			md.setAccessible(true);
			Object depth = md.invoke(targets);
			java.lang.reflect.Method mi = depth.getClass().getMethod("getTextureId");
			mi.setAccessible(true);
			int id = (Integer) mi.invoke(depth);
			int prev = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
			org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, id);
			int w = org.lwjgl.opengl.GL11.glGetTexLevelParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_TEXTURE_WIDTH);
			int h = org.lwjgl.opengl.GL11.glGetTexLevelParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_TEXTURE_HEIGHT);
			float[] out = new float[w * h];
			org.lwjgl.opengl.GL11.glGetTexImage(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_DEPTH_COMPONENT,
					org.lwjgl.opengl.GL11.GL_FLOAT, out);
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

	private static void stSnap() {
		stFrames = com.origin.client.client.hud.FrameStats.frames();
		stWalks = com.origin.client.client.render.SmartTerrainUpdates.totalMainWalks;
		stMainNs = com.origin.client.client.render.SmartTerrainUpdates.totalMainNanos;
		stShadowWalks = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks;
		stShadowNs = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos;
	}

	/** Since stSnap(): frames, main and shadow chunk walks Sodium really ran, CPU ms per walk. CPU-side only. */
	private static String stMeasured() {
		long f = com.origin.client.client.hud.FrameStats.frames() - stFrames;
		long w = com.origin.client.client.render.SmartTerrainUpdates.totalMainWalks - stWalks;
		long mainNs = com.origin.client.client.render.SmartTerrainUpdates.totalMainNanos - stMainNs;
		long sw = com.origin.client.client.render.SmartTerrainUpdates.totalShadowWalks - stShadowWalks;
		long shNs = com.origin.client.client.render.SmartTerrainUpdates.totalShadowNanos - stShadowNs;
		return String.format(java.util.Locale.ROOT,
				"frames=%d mainWalks=%d mainWalkMs/frame=%.3f (%.3f per walk) shadowWalks=%d shadowWalkMs=%.3f",
				f, w, f == 0 ? 0.0 : mainNs / 1e6 / f, w == 0 ? 0.0 : mainNs / 1e6 / w,
				sw, sw == 0 ? 0.0 : shNs / 1e6 / sw);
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
			fitBaseYaw = mc.player.yRot;   // 1.16.5: plain Entity fields (getYRot/setXRot are 1.17+)
			mc.player.xRot = 0f;
			mc.options.fov = 30;   // plain field pre-1.19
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
			showLayers(mc, true);
			mc.options.fov = 70;
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			return false;
		}
		boolean noLayer = fitStep == total - 1;
		String[] look = FIT_LOOKS[noLayer ? 0 : fitStep / perLook];
		com.origin.client.client.cosmetics.CosmeticsService.devWear(
				new com.origin.client.client.cosmetics.CosmeticsService.Look(null, look[0], look[1], look[2], null));
		showLayers(mc, !noLayer);
		float rel = noLayer ? 90f : (Float) FIT_VIEWS[fitStep % perLook][0];
		OriginFreelookState.cameraYaw = fitBaseYaw + rel;
		OriginFreelookState.cameraPitch = 12f;
		OriginFreelookState.active = true;
		fitStep++;
		nextAt = System.currentTimeMillis() + (noLayer ? 3000 : 1500);   // the layer change goes via the server
		return true;
	}

	/**
	 * Shows / hides the skin's hat + jacket layers. 1.16.5 Options has only the flip
	 * (toggleModelPart(part), what the Skin Customization buttons call; the
	 * (part, on) form is 1.17+), so flip just the parts that differ.
	 */
	private static void showLayers(Minecraft mc, boolean on) {
		for (net.minecraft.world.entity.player.PlayerModelPart part : new net.minecraft.world.entity.player.PlayerModelPart[] {
				net.minecraft.world.entity.player.PlayerModelPart.HAT, net.minecraft.world.entity.player.PlayerModelPart.JACKET}) {
			if (mc.options.getModelParts().contains(part) != on) {
				mc.options.toggleModelPart(part);
			}
		}
	}

	private static boolean press(Minecraft mc, String label) {
		for (net.minecraft.client.gui.components.events.GuiEventListener child : mc.screen.children()) {
			if (child instanceof AbstractButton) {
				AbstractButton b = (AbstractButton) child;
				if (b.active && label.equals(b.getMessage().getString())) {
					b.onPress();
					return true;
				}
			}
		}
		return false;
	}

	// ---- In-world smoke step (boot-smoke + the dev-shots design set), ported from 1.21.1 ----
	// The screen sets never enter a world, so a mod that boots to the title and then breaks the moment a
	// world loads (HUD, mod menu over a world, Save and Quit) passed every gate. This is the one in-world
	// route both gates share, turned on per module by "inworld": true in src/mods/live-modules.json:
	//   boot-smoke.yml -> smoke.py --inworld DIR -> env ORIGIN_SMOKE_WORLD=DIR (OriginClientMod.onEndTick)
	//   dev-shots.yml design set -> env ORIGIN_INWORLD=1 (OriginDevShots.finish hands over to it)
	// Steps, each with a deadline: make (or reopen) a flat test world straight through this era's world API
	// (no button pressing: the world set's label route stays its own), wait until Origin's HUD has really drawn
	// (HudElements.passes climbing), shoot it, open the Mod Menu over the world, shoot it, Save and Quit
	// back to the title. One verdict line, gated by smoke.py and check_shots.py:
	//   [origin-smoke] in-world: PASS      or      [origin-smoke] in-world: FAIL <reason>
	// A throw or a missed deadline is a FAIL, never a hang. It always ends with onEnd + mc.stop().
	// Java 8 syntax on purpose: the same block compiles on 1.16.5.
	static final String SMOKE_WORLD = "origin-smoke";
	private static final long IW_LOAD_MS = 240_000, IW_QUIT_MS = 90_000;
	private static int iw = 0;
	private static long iwAt = 0, iwFrom = 0, iwHudFrom = -1, iwHudAt = 0;
	private static Boolean iwLimitUnfocused;
	private static boolean iwDone;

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
					log("[origin-smoke] in-world: starting (" + (mc.getLevelSource().levelExists(SMOKE_WORLD) ? "reopening" : "creating")
							+ " flat world '" + SMOKE_WORLD + "')");
					// Xvfb has no window manager, so the window is never "active": with Limit Unfocused FPS on,
					// Origin's HUD skips itself (FrameWatch.idle). Off for the step, restored at the end.
					iwLimitUnfocused = Mods.bool(Mods.PERFORMANCE_ID, "limitUnfocusedFps");
					Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);
					if (mc.getWindow().getWidth() < 1280) {
						org.lwjgl.glfw.GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1280, 720);   // 1.16.5: no Window.setWindowed   // boot-smoke's 854x480 default is too small to read
					}
					if (mc.getLevelSource().levelExists(SMOKE_WORLD)) {
						mc.loadLevel(SMOKE_WORLD);
					} else {
						net.minecraft.world.level.LevelSettings settings = new net.minecraft.world.level.LevelSettings("Origin Smoke",
								net.minecraft.world.level.GameType.SURVIVAL, false, net.minecraft.world.Difficulty.PEACEFUL, true,
								new net.minecraft.world.level.GameRules(), net.minecraft.world.level.DataPackConfig.DEFAULT);
						net.minecraft.core.RegistryAccess.RegistryHolder ra = net.minecraft.core.RegistryAccess.builtin();
						// javap: Minecraft.createLevel(String, LevelSettings, RegistryAccess$RegistryHolder, WorldGenSettings)
						mc.createLevel(SMOKE_WORLD, settings, ra, flatPreset().create(ra, 20261027L, false, false));
					}
					iw = 1;
					iwFrom = now;
					break;
				}
				case 1: {
					if (now - iwFrom > IW_LOAD_MS) {
						inWorldEnd(mc, false, "world not playable after " + IW_LOAD_MS / 1000 + " s (screen: "
								+ (mc.screen == null ? "none" : mc.screen.getClass().getSimpleName()) + ", player: "
								+ (mc.player != null) + ", HUD passes: " + com.origin.client.client.hud.HudElements.passes + ")", onEnd);
						return;
					}
					if (mc.screen instanceof PauseScreen) {
						mc.setScreen(null);   // lost focus under Xvfb
					}
					if (mc.level == null || mc.player == null || mc.screen != null) {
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
					grab(mc, dir, "inworld_hud_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					log("[origin-smoke] in-world: HUD up (" + passes + " HUD passes)");
					// Every hook class is loaded by now (the arm, camera, keys and the entity
					// renderers); a hook that silently didn't apply fails the step here.
					String oldAnimMissing = com.origin.client.client.mods.OldAnimations.missingHooks();
					if (!oldAnimMissing.isEmpty()) {
						inWorldEnd(mc, false, "1.7 Animations hooks not applied: " + oldAnimMissing, onEnd);
						return;
					}
					log("[origin-smoke] in-world: 1.7 Animations hooks applied ("
							+ com.origin.client.client.mods.OldAnimations.hooks().length + ")");
					// 1.7 Animations shots: sword + shield given on the integrated server (the
					// inventory syncs back like a real server's), the mod switched on for the shots.
					Mods.setOn(com.origin.client.client.mods.OldAnimations.MOD, true);
					oldAnimItems(mc, true, true);
					iw = 10;
					iwAt = now + 2000;
					break;
				}
				case 10: {
					grab(mc, dir, "inworld_oldanim_idle_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					mc.options.keyUse.setDown(true);   // the real use path: sword passes, the off-hand shield raises
					iw = 11;
					iwAt = now + 1200;
					break;
				}
				case 11: {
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
					break;
				}
				case 13: {
					mc.options.keyUse.setDown(true);   // sword alone: the looks-only 1.7 sword block
					iw = 14;
					iwAt = now + 1200;
					break;
				}
				case 14: {
					log("[origin-smoke] in-world: 1.7 Animations sword block " + (mc.player != null
							&& com.origin.client.client.mods.OldAnimations.swordBlocking(mc.player) ? "raised" : "NOT raised"));
					grab(mc, dir, "inworld_oldanim_block_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					mc.options.keyUse.setDown(false);
					oldAnimItems(mc, false, false);
					mc.setScreen(new com.origin.client.client.gui.OriginModMenuScreen(null,
							com.origin.client.client.mods.OldAnimations.MOD));
					iw = 12;
					iwAt = now + 2500;
					break;
				}
				case 12: {
					grab(mc, dir, "inworld_oldanim_page_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					Mods.setOn(com.origin.client.client.mods.OldAnimations.MOD, false);
					mc.setScreen(null);
					iw = 2;
					iwAt = now + 1000;
					break;
				}
				case 2: {
					mc.setScreen(new com.origin.client.client.gui.OriginModMenuScreen());
					iw = 3;
					iwAt = now + 2500;
					break;
				}
				case 3: {
					if (!(mc.screen instanceof com.origin.client.client.gui.OriginModMenuScreen)) {
						inWorldEnd(mc, false, "mod menu did not open over the world (screen: "
								+ (mc.screen == null ? "none" : mc.screen.getClass().getSimpleName()) + ")", onEnd);
						return;
					}
					grab(mc, dir, "inworld_modmenu_" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ".png");
					log("[origin-smoke] in-world: mod menu open");
					iw = 4;
					iwAt = now + 1500;
					break;
				}
				case 4: {
					// Vanilla's Save and Quit (PauseScreen's disconnect path, javap: ClientLevel.disconnect, then
					// Minecraft.clearLevel(Screen), which blocks until the integrated server has saved), then the title.
					mc.setScreen(null);
					if (mc.level != null) {
						mc.level.disconnect();
					}
					mc.clearLevel(new net.minecraft.client.gui.screens.GenericDirtMessageScreen(new net.minecraft.network.chat.TranslatableComponent("menu.savingLevel")));
					mc.setScreen(new TitleScreen());
					iw = 5;
					iwFrom = now;
					break;
				}
				case 5: {
					if (mc.level == null && mc.getSingleplayerServer() == null && mc.screen instanceof TitleScreen) {
						log("[origin-smoke] in-world: quit clean (saved, back on the title)");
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

	/** Sword in the main hand and a shield in the off hand (each or both cleared), set on the integrated server. */
	static void oldAnimItems(Minecraft mc, final boolean sword, final boolean shield) {
		final net.minecraft.client.server.IntegratedServer server = mc.getSingleplayerServer();
		if (server == null || mc.player == null) {
			return;
		}
		final java.util.UUID id = mc.player.getUUID();
		server.execute(() -> {
			net.minecraft.server.level.ServerPlayer sp = server.getPlayerList().getPlayer(id);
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

	/** The client's private WorldPreset.FLAT (javap: private static final on this era), found by its description key. */
	private static net.minecraft.client.gui.screens.worldselection.WorldPreset flatPreset() throws ReflectiveOperationException {
		for (java.lang.reflect.Field f : net.minecraft.client.gui.screens.worldselection.WorldPreset.class.getDeclaredFields()) {
			if (java.lang.reflect.Modifier.isStatic(f.getModifiers())
					&& f.getType() == net.minecraft.client.gui.screens.worldselection.WorldPreset.class) {
				f.setAccessible(true);
				net.minecraft.client.gui.screens.worldselection.WorldPreset p = (net.minecraft.client.gui.screens.worldselection.WorldPreset) f.get(null);
				if (p != null && p.description() instanceof net.minecraft.network.chat.TranslatableComponent
						&& "generator.flat".equals(((net.minecraft.network.chat.TranslatableComponent) p.description()).getKey())) {
					return p;
				}
			}
		}
		throw new IllegalStateException("no generator.flat WorldPreset");
	}

	static void grab(Minecraft mc, String dir, String name) {
		Screenshot.grab(new File(dir), name, mc.getWindow().getWidth(), mc.getWindow().getHeight(),
				mc.getMainRenderTarget(), c -> {
				});
		com.origin.client.OriginClient.LOGGER.info("[dev-shots] captured {}", name);
	}

	static void log(String msg) {
		com.origin.client.OriginClient.LOGGER.info(msg);
	}
}
