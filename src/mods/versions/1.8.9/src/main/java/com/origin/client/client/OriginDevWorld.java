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
 * Hitbox, Rain and Snow, Nametags in F5), Armor Status' hotbar slots (armorStep), then your player in third person wearing head, face and back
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
		if (asMidSwing && mc.thePlayer != null) {
			mc.thePlayer.isSwingInProgress = true;
			mc.thePlayer.swingProgressInt = 2;   // holds the arm half way through its swing
		}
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
				phase = 70;
				return;
			}
			if (phase == 70) {
				if (armorStep(mc, dir)) {
					return;
				}
				phase = 71;
				return;
			}
			if (phase == 71) {
				if (smoothStep(mc, dir)) {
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

	// ---- the smoothness fixes that only show in a world: a full player list, markers on real screen pixels,
	// the potion list under two pop-ups, the sky between two ticks ----
	/** Dev shots only: the player list as if Tab were held (OriginClientMod.tickTabList). */
	static volatile boolean showTabList = false;
	private static final String[] SMOOTH_SHOTS = {"tablist_70", "markers", "potions_under_popups"};
	private static int smoothStep = 0;
	private static int smoothGuiScale;
	private static final java.util.List<java.util.UUID> SMOOTH_FAKES = new java.util.ArrayList<java.util.UUID>();
	private static com.origin.client.client.waypoints.Waypoints.Waypoint smoothMark;
	private static final java.util.Map<String, Boolean> SMOOTH_ON = new java.util.HashMap<String, Boolean>();

	private static void smoothOn(String mod, boolean on) {
		if (!SMOOTH_ON.containsKey(mod)) {
			SMOOTH_ON.put(mod, Mods.on(mod));
		}
		Mods.setOn(mod, on);
	}

	@SuppressWarnings("unchecked")
	private static java.util.Map<java.util.UUID, net.minecraft.client.network.NetworkPlayerInfo> playerInfos(Minecraft mc) {
		return com.origin.client.client.util.Reflect.get(mc.thePlayer.sendQueue,
				new java.util.HashMap<java.util.UUID, net.minecraft.client.network.NetworkPlayerInfo>(), "playerInfoMap", "field_147310_i");
	}

	private static boolean smoothStep(Minecraft mc, String dir) {
		if (mc.currentScreen instanceof GuiIngameMenu) {
			mc.displayGuiScreen(null);
		}
		if (smoothStep > 0 && smoothStep <= SMOOTH_SHOTS.length) {
			OriginDevShots.grab(mc, dir, SMOOTH_SHOTS[smoothStep - 1] + "_1920x1080.png");
		}
		switch (smoothStep++) {
			case 0:
				smoothGuiScale = mc.gameSettings.guiScale;
				mc.gameSettings.guiScale = 3;
				for (int i = 0; i < 70; i++) {
					java.util.UUID id = new java.util.UUID(0x4000L, 0x8000000000000000L + i);
					net.minecraft.client.network.NetworkPlayerInfo info = new net.minecraft.client.network.NetworkPlayerInfo(
							new com.mojang.authlib.GameProfile(id, "LongPlayerName" + i));
					info.setDisplayName(new net.minecraft.util.ChatComponentText("\u00a76[MVP++] LongPlayerName" + i));
					playerInfos(mc).put(id, info);
					SMOOTH_FAKES.add(id);
				}
				showTabList = true;
				break;
			case 1:
				showTabList = false;
				for (java.util.UUID id : SMOOTH_FAKES) {
					playerInfos(mc).remove(id);
				}
				mc.gameSettings.guiScale = 4;
				smoothOn("directionhud", true);
				smoothOn("waypoints", true);
				net.minecraft.util.Vec3 look = mc.thePlayer.getLook(1f);
				smoothMark = new com.origin.client.client.waypoints.Waypoints.Waypoint();
				smoothMark.name = "Base";
				smoothMark.iconColor = 0xFFFFAA00;
				smoothMark.x = (int) Math.floor(mc.thePlayer.posX + look.xCoord * 14);
				smoothMark.y = (int) Math.floor(mc.thePlayer.posY + 2);
				smoothMark.z = (int) Math.floor(mc.thePlayer.posZ + look.zCoord * 14);
				com.origin.client.client.waypoints.Waypoints.add(smoothMark);
				break;
			case 2:
				com.origin.client.client.waypoints.Waypoints.remove(smoothMark);
				smoothOn("potionhud", true);
				asRun(mc, "effect @a minecraft:speed 60 1", "effect @a minecraft:strength 60 0");
				com.origin.client.client.social.SocialToast.message(mc, "00000000000040008000000000000001", "Steve", "gg");
				com.origin.client.client.social.SocialToast.invite(mc, "00000000000040008000000000000002", "Alex");
				break;
			default:
				asRun(mc, "effect @a clear");
				com.origin.client.client.social.SocialToast.clearAll();
				skyCheck(mc);
				for (java.util.Map.Entry<String, Boolean> e : SMOOTH_ON.entrySet()) {
					Mods.setOn(e.getKey(), e.getValue());
				}
				mc.gameSettings.guiScale = smoothGuiScale;
				return false;
		}
		nextAt = System.currentTimeMillis() + 2500;
		return true;
	}

	/** Time Passage at speed 20: the sky's angle over the frames of two ticks must only ever go up. */
	private static void skyCheck(Minecraft mc) {
		boolean on = Mods.on("timechanger"), passage = Mods.bool("timechanger", "timePassage");
		double speed = Mods.num("timechanger", "speed");
		try {
			Mods.setOn("timechanger", true);
			Mods.set("timechanger", "timePassage", true);
			Mods.set("timechanger", "speed", 20.0);
			java.lang.reflect.Method tick = OriginClientMod.class.getDeclaredMethod("applyTimeChanger", Minecraft.class);
			tick.setAccessible(true);
			java.lang.reflect.Field self = null;
			for (java.lang.reflect.Field f : OriginClientMod.class.getDeclaredFields()) {
				if (f.getType() == OriginClientMod.class) {
					self = f;
				}
			}
			Object mod = null;
			if (self != null) {
				self.setAccessible(true);
				mod = self.get(null);
			}
			StringBuilder out = new StringBuilder();
			float last = -1;
			boolean up = true;
			for (int t = 0; t < 2; t++) {
				tick.invoke(mod, mc);
				for (int f = 0; f < 4; f++) {
					OriginClientMod.timePassageFrame(f / 4f);
					float a = mc.theWorld.getCelestialAngle(f / 4f);
					up &= a > last;
					last = a;
					out.append(String.format(java.util.Locale.ROOT, " %.6f", a));
				}
			}
			log("[dev-shots] sky angle over two ticks:" + out + (up ? " (only goes up)" : " (JUMPS BACK)"));
		} catch (Throwable t) {
			log("[dev-shots] sky check: " + t);
		} finally {
			Mods.set("timechanger", "speed", speed);
			Mods.set("timechanger", "timePassage", passage);
			Mods.setOn("timechanger", on);
		}
	}

	// ---- Armor Status -> Hotbar Slots (1.21.1's armorShieldStep without what 1.8.9 doesn't have: shields, the
	// offhand, the attack indicator, the left hand, item cooldowns) ----
	/** Each shot's name; armorStep sets a shot up, waits, then grabs it on its next call. */
	private static final String[] AS_SHOTS = {"armorslots_gui4", "armorslots_gui2", "armorslots_one_missing_percent",
			"armorslots_edit_hud", "armorslots_page"};
	private static final String AS_ID = com.origin.client.client.hud.ArmorSlotsHud.ID;
	private static int asStep = 0;
	private static int asGuiScale;
	private static boolean asArmorOn, asLimit;

	/** One step of these shots; false once every one is taken and everything they changed is put back. */
	private static boolean armorStep(Minecraft mc, String dir) {
		if (mc.currentScreen instanceof GuiIngameMenu) {
			mc.displayGuiScreen(null);
		}
		if (asStep > 0 && asStep <= AS_SHOTS.length) {
			OriginDevShots.grab(mc, dir, AS_SHOTS[asStep - 1] + "_1920x1080.png");
		}
		switch (asStep++) {
			case 0:
				asGuiScale = mc.gameSettings.guiScale;
				asArmorOn = Mods.on("armorhud");
				asLimit = Mods.bool(Mods.PERFORMANCE_ID, "limitUnfocusedFps");
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);
				Mods.setOn("armorhud", true);
				Mods.set("armorhud", "hotbarSlots", true);
				asRun(mc, "replaceitem entity @a slot.armor.head minecraft:diamond_helmet 1 70",
						"replaceitem entity @a slot.armor.chest minecraft:diamond_chestplate 1 150",
						"replaceitem entity @a slot.armor.legs minecraft:diamond_leggings 1 330",
						"replaceitem entity @a slot.armor.feet minecraft:diamond_boots 1 390");
				mc.gameSettings.guiScale = 4;
				break;
			case 1:
				mc.gameSettings.guiScale = 2;
				break;
			case 2:
				mc.gameSettings.guiScale = 4;
				Mods.set("armorhud", "damageDisplay", "Percent");
				asRun(mc, "replaceitem entity @a slot.armor.chest air",
						"replaceitem entity @a slot.armor.head minecraft:diamond_helmet");   // unworn: 100%, no bar
				break;
			case 3:
				Mods.set("armorhud", "damageDisplay", "Value");
				mc.displayGuiScreen(new com.origin.client.client.hud.HudEditorScreen());
				break;
			case 4:
				mc.displayGuiScreen(new com.origin.client.client.gui.OriginModMenuScreen(null, "armorhud"));
				break;
			default:
				if (asMatch == 0) {
					mc.displayGuiScreen(null);
				}
				if (asMatch <= AS_MATCH.length && armorMatchStep(mc, dir)) {
					return true;
				}
				asMatch = AS_MATCH.length + 1;
				if (armorMoveStep(mc, dir)) {
					return true;
				}
				asRun(mc, "clear @a");
				Mods.set("armorhud", "hotbarSlots", false);
				Mods.setOn("armorhud", asArmorOn);
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", asLimit);
				mc.gameSettings.guiScale = asGuiScale;
				log("[dev-shots] armor slots shots done");
				return false;
		}
		nextAt = System.currentTimeMillis() + 2500;
		return true;
	}

	/** The strip against the hotbar: {shot, ground, sword in hand, what else}. "before" = the match switched off. */
	private static final String[][] AS_MATCH = {
			{"grass_hand_before", "grass", "", "before"}, {"grass_hand", "grass", "", ""},
			{"grass_sword_before", "grass", "sword", "before"}, {"grass_sword", "grass", "sword", ""},
			{"snow_hand_before", "snow", "", "before"}, {"snow_hand", "snow", "", ""},
			{"snow_sword_before", "snow", "sword", "before"}, {"snow_sword", "snow", "sword", ""},
			{"snow_sword_midswing", "snow", "sword", "swing"},
			{"snow_f5", "snow", "sword", "f5"}, {"snow_clear_pack", "snow", "", "pack"},
			{"dark_hand_before", "obsidian", "", "before"}, {"dark_hand", "obsidian", "", ""},
			{"dark_sword_before", "obsidian", "sword", "before"}, {"dark_sword", "obsidian", "sword", ""}};
	private static final String CLEAR_PACK = "origin-dev-clear-hotbar";
	private static int asMatch;
	private static boolean asMidSwing;

	/** One step of the colour shots: only a helmet worn, so three of the strip's cells are empty. False when done. */
	private static boolean armorMatchStep(Minecraft mc, String dir) {
		if (asMatch > 0) {
			OriginDevShots.grab(mc, dir, "armorslots_match_" + AS_MATCH[asMatch - 1][0] + "_1920x1080.png");
			if (AS_MATCH[asMatch - 1][3].equals("pack")) {
				mc.getResourcePackRepository().setRepositories(
						new java.util.ArrayList<net.minecraft.client.resources.ResourcePackRepository.Entry>());
				mc.refreshResources();
			}
		}
		boolean end = asMatch == AS_MATCH.length;
		String[] s = end ? new String[]{"", "grass", "", ""} : AS_MATCH[asMatch++];
		com.origin.client.client.hud.ArmorSlotsHud.matchOff = s[3].equals("before");
		asMidSwing = s[3].equals("swing");
		mc.gameSettings.thirdPersonView = s[3].equals("f5") ? 1 : 0;
		mc.thePlayer.rotationPitch = end ? 0f : 30f;   // flat ground behind the whole bottom row
		boolean dark = s[1].equals("obsidian");   // a closed room with no light in it
		asRun(mc, "replaceitem entity @a slot.armor.chest air", "replaceitem entity @a slot.armor.legs air",
				"replaceitem entity @a slot.armor.feet air",
				"replaceitem entity @a slot.hotbar.0 " + (s[2].equals("sword") ? "minecraft:diamond_sword" : "air"),
				"execute @a ~ ~ ~ fill ~-9 ~ ~-9 ~9 ~6 ~9 minecraft:air",
				"execute @a ~ ~ ~ fill ~-9 ~-1 ~-9 ~9 " + (dark ? "~6 ~9 minecraft:obsidian 0 hollow" : "~-1 ~9 minecraft:" + s[1]));
		if (s[3].equals("pack")) {
			clearHotbarPack(mc);
		}
		nextAt = System.currentTimeMillis() + 2000;
		return !end;
	}

	/** The strip handled in Edit HUD; GUI 3 is 640 wide, GUI 4 only 480. */
	private static final String[] AS_MOVES = {"clicked_then_narrower", "nudged", "nudged_then_narrower", "dragged_back_down", "biggest"};
	private static int asMove;

	/** One step of those: even steps open Edit HUD, odd ones use the mouse in it; false when done. */
	private static boolean armorMoveStep(Minecraft mc, String dir) {
		switch (asMove++) {
			case 0:
				asRun(mc, "replaceitem entity @a slot.armor.chest minecraft:diamond_chestplate 1 150",
						"replaceitem entity @a slot.armor.legs minecraft:diamond_leggings 1 330");
				mc.gameSettings.guiScale = 3;
				mc.displayGuiScreen(new com.origin.client.client.hud.HudEditorScreen());
				break;
			case 1:
				asDrag(mc, 41, 20, 0, 0);
				asStored("click without moving");
				asDrag(mc, 41, 20, 1, 1);
				asStored("1 px jitter");
				mc.displayGuiScreen(null);
				mc.gameSettings.guiScale = 4;
				break;
			case 2:
				OriginDevShots.grab(mc, dir, "armorslots_" + AS_MOVES[0] + "_1920x1080.png");
				mc.gameSettings.guiScale = 3;
				mc.displayGuiScreen(new com.origin.client.client.hud.HudEditorScreen());
				break;
			case 3:
				asDrag(mc, 41, 20, 12, -9);
				asStored("nudged 12 right, 9 up");
				mc.displayGuiScreen(null);
				break;
			case 4:
				OriginDevShots.grab(mc, dir, "armorslots_" + AS_MOVES[1] + "_1920x1080.png");
				mc.gameSettings.guiScale = 4;
				break;
			case 5:
				OriginDevShots.grab(mc, dir, "armorslots_" + AS_MOVES[2] + "_1920x1080.png");
				mc.displayGuiScreen(new com.origin.client.client.hud.HudEditorScreen());
				break;
			case 6:
				asDrag(mc, 41, 20, 0, 60);
				asStored("dragged to the bottom edge");
				mc.displayGuiScreen(null);
				break;
			case 7:
				OriginDevShots.grab(mc, dir, "armorslots_" + AS_MOVES[3] + "_1920x1080.png");
				mc.displayGuiScreen(new com.origin.client.client.hud.HudEditorScreen());
				break;
			case 8: {
				// Esc with the resize handle (top right corner) held keeps the size; R resets the spot
				com.origin.client.client.hud.HudEditorScreen editor = (com.origin.client.client.hud.HudEditorScreen) mc.currentScreen;
				double[] at = asBox(mc);
				editor.mouseClicked(at[0] + at[2] + 2, at[1] - 2, 0);
				editor.mouseDragged(at[0] + at[2] + 32, at[1] - 22, 0, 30, -20);
				editor.onClose();
				asStored("Esc while resizing");
				mc.displayGuiScreen(editor);
				try {
					java.lang.reflect.Field hovered = editor.getClass().getDeclaredField("hoveredId");   // the mouse isn't ours to move
					hovered.setAccessible(true);
					hovered.set(editor, AS_ID);
				} catch (ReflectiveOperationException e) {
					log("[dev-shots] hoveredId: " + e);
				}
				editor.keyPressed(org.lwjgl.input.Keyboard.KEY_R, 0, 0);
				asStored("R");
				// from the default spot, the handle pulled as far as it goes: the strip must not reach the hotbar
				at = asBox(mc);
				editor.mouseClicked(at[0] + at[2] + 2, at[1] - 2, 0);
				editor.mouseDragged(at[0] + at[2] + 302, at[1] - 202, 0, 300, -200);
				editor.mouseReleased(at[0] + at[2] + 302, at[1] - 202, 0);
				asStored("biggest by handle at " + editor.width + " wide, box " + java.util.Arrays.toString(asBox(mc)));
				com.origin.client.client.mods.ModsConfigAccess.resetHud(AS_ID);
				for (int i = 0; i < 60; i++) {
					editor.mouseScrolled(at[0], at[1], 1);   // hoveredId is still the strip
				}
				asStored("biggest by wheel, box " + java.util.Arrays.toString(asBox(mc)));
				mc.displayGuiScreen(null);
				break;
			}
			case 9:
				OriginDevShots.grab(mc, dir, "armorslots_" + AS_MOVES[4] + "_1920x1080.png");
				com.origin.client.client.mods.ModsConfigAccess.resetHud(AS_ID);
				return false;
			default:
				return false;
		}
		nextAt = System.currentTimeMillis() + 2000;
		return true;
	}

	/** The strip's box now: x, y, w, h in GUI px. */
	private static double[] asBox(Minecraft mc) {
		for (com.origin.client.client.hud.HudElements.Element e : com.origin.client.client.hud.HudElements.ALL) {
			if (e.id().equals(AS_ID)) {
				com.origin.client.client.hud.HudPos pos = e.pos();
				int[] size = e.measure().apply(mc);
				double w = size[0] * pos.scale, h = size[1] * pos.scale;
				return new double[]{pos.x(mc.currentScreen.width, w), pos.y(mc.currentScreen.height, h), w, h};
			}
		}
		throw new IllegalStateException("no armor strip");
	}

	/** Presses the left button on the strip (px, py from its corner), moves by dx, dy if not 0, and lets go. */
	private static void asDrag(Minecraft mc, double px, double py, double dx, double dy) {
		com.origin.client.client.hud.HudEditorScreen editor = (com.origin.client.client.hud.HudEditorScreen) mc.currentScreen;
		double[] at = asBox(mc);
		double x = at[0] + px, y = at[1] + py;
		editor.mouseClicked(x, y, 0);
		if (dx != 0 || dy != 0) {
			editor.mouseDragged(x + dx, y + dy, 0, dx, dy);
		}
		editor.mouseReleased(x + dx, y + dy, 0);
	}

	/** Logs the strip's stored spot, in memory and in the settings file. */
	private static void asStored(String after) {
		String file;
		try {
			com.google.gson.JsonObject json = new com.google.gson.JsonParser().parse(new String(java.nio.file.Files.readAllBytes(
					com.origin.client.OriginClient.configDir().resolve("originclient-mods.json")), "UTF-8")).getAsJsonObject();
			file = json.has("hud") && json.getAsJsonObject("hud").has(AS_ID) ? json.getAsJsonObject("hud").get(AS_ID).toString() : "none";
		} catch (Exception e) {
			file = e.toString();
		}
		log("[dev-shots] strip after " + after + ": memory "
				+ java.util.Arrays.toString(com.origin.client.client.mods.ModsConfigAccess.hud(AS_ID)) + ", file " + file);
	}

	/** Switches on a pack whose hotbar has nothing at all in its first two cells: no copied square may show there. */
	private static void clearHotbarPack(Minecraft mc) {
		try {
			java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(256, 256, java.awt.image.BufferedImage.TYPE_INT_ARGB);
			for (int x = 41; x < 182; x++) {
				for (int y = 0; y < 22; y++) {
					img.setRGB(x, y, (x - 1) % 20 == 0 || y == 0 || y == 21 ? 0xFFFFFFFF : 0xBA102010);
				}
			}
			java.nio.file.Path root = mc.getResourcePackRepository().getDirResourcepacks().toPath().resolve(CLEAR_PACK);
			java.nio.file.Path art = root.resolve("assets/minecraft/textures/gui");
			java.nio.file.Files.createDirectories(art);
			java.nio.file.Files.write(root.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1,\"description\":\"dev\"}}".getBytes("UTF-8"));
			javax.imageio.ImageIO.write(img, "png", art.resolve("widgets.png").toFile());
			net.minecraft.client.resources.ResourcePackRepository repo = mc.getResourcePackRepository();
			repo.updateRepositoryEntriesAll();
			java.util.List<net.minecraft.client.resources.ResourcePackRepository.Entry> on =
					new java.util.ArrayList<net.minecraft.client.resources.ResourcePackRepository.Entry>();
			for (net.minecraft.client.resources.ResourcePackRepository.Entry e : repo.getRepositoryEntriesAll()) {
				if (e.getResourcePackName().equals(CLEAR_PACK)) {
					on.add(e);
				}
			}
			repo.setRepositories(on);
			log("[dev-shots] clear hotbar pack on: " + !on.isEmpty());
			mc.refreshResources();
		} catch (java.io.IOException e) {
			log("[dev-shots] clear hotbar pack failed: " + e);
		}
	}

	private static void asRun(Minecraft mc, String... cmds) {
		featServer(mc, java.util.Arrays.asList(cmds));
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
