package com.origin.client.client;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import com.origin.client.client.gui.OriginModMenuScreen;
import com.origin.client.client.hud.ArmorSlotsHud;
import com.origin.client.client.hud.HudEditorScreen;
import com.origin.client.client.hud.HudElements;
import com.origin.client.client.hud.HudPos;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.mods.ModsConfigAccess;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * DEV-ONLY: the world set's shots of Armor Status -> Hotbar Slots and Broken Shield Tint (OriginDevWorld, phase 70).
 * The same shots, in the same order and with the same names, as 1.21.1's OriginDevWorld. One text for 1.16.5 to
 * 1.19.4, so Java 8 syntax; what differs per version is at the bottom.
 */
final class DevArmorShots {
	private DevArmorShots() {
	}

	/** Each shot's name; step() sets a shot up, waits, then grabs it on its next call. */
	private static final String[] SHOTS = {"armorslots_gui4", "armorslots_gui2", "armorslots_cooldowns",
			"armorslots_indicator", "armorslots_lefthanded", "armorslots_one_missing_percent", "armorslots_edit_hud",
			"armorslots_page", "shieldtint_page", "shieldtint_own_first_person", "shieldtint_own_f5",
			"shieldtint_own_back_to_normal", "shieldtint_others", "shieldtint_others_raised_again"};
	private static int step = 0;
	private static boolean swinging, midSwing;
	private static int oldGuiScale;
	private static boolean oldArmorOn, oldLimit;
	private static DevPlayer broken, fine;

	/** Every client tick: holds the attack indicator, or the arm half way through a swing, for its shot. */
	static void tick(Minecraft mc) {
		if (mc.player == null) {
			return;
		}
		if (swinging) {
			mc.player.resetAttackStrengthTicker();
		}
		if (midSwing) {
			mc.player.swingingArm = InteractionHand.MAIN_HAND;
			mc.player.swinging = true;
			mc.player.swingTime = 2;
		}
	}

	/** One step; how long to wait for the next in ms, or -1 once every shot is taken and everything is put back. */
	static long step(Minecraft mc, String dir) {
		if (mc.screen instanceof PauseScreen) {
			mc.setScreen(null);
		}
		if (mc.getOverlay() != null) {
			return 1000;   // resource packs are reloading: ask again in a second
		}
		if (step > 0 && step <= SHOTS.length) {
			OriginDevWorld.grab(mc, dir, SHOTS[step - 1] + "_1920x1080.png");
		}
		ItemCooldowns cooldowns = mc.player.getCooldowns();
		switch (step++) {
			case 0:
				oldGuiScale = guiScale(mc);
				oldArmorOn = Mods.on("armorhud");
				oldLimit = Mods.bool(Mods.PERFORMANCE_ID, "limitUnfocusedFps");
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);   // no focused window on Xvfb
				Mods.setOn("armorhud", true);
				Mods.set("armorhud", "hotbarSlots", true);
				Mods.setOn("shieldtint", true);
				// a flat, lit stage that stays the same for all of these shots
				server(mc, "gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false",
						"time set 6000", "weather clear", "difficulty peaceful",
						"execute at @p run fill ~-9 ~ ~-9 ~9 ~6 ~9 minecraft:air",
						"execute at @p run fill ~-9 ~-1 ~-9 ~9 ~-1 ~9 minecraft:grass_block",
						item("armor.head", "minecraft:diamond_helmet{Damage:70}"),
						item("armor.chest", "minecraft:diamond_chestplate{Damage:150}"),
						item("armor.legs", "minecraft:diamond_leggings{Damage:330}"),
						item("armor.feet", "minecraft:diamond_boots{Damage:390}"));
				gui(mc, 4);
				break;
			case 1:
				gui(mc, 2);
				break;
			case 2:
				gui(mc, 4);
				cooldowns.addCooldown(Items.ENDER_PEARL, 400);
				cooldowns.addCooldown(Items.CHORUS_FRUIT, 300);
				break;
			case 3:
				indicator(mc, AttackIndicatorStatus.HOTBAR);
				swinging = true;
				break;
			case 4:
				swinging = false;
				indicator(mc, AttackIndicatorStatus.CROSSHAIR);
				mainHand(mc, HumanoidArm.LEFT);
				OriginDevWorld.oldAnimItems(mc, true, true);
				break;
			case 5:
				mainHand(mc, HumanoidArm.RIGHT);
				OriginDevWorld.oldAnimItems(mc, false, false);
				cooldowns.removeCooldown(Items.ENDER_PEARL);
				cooldowns.removeCooldown(Items.CHORUS_FRUIT);
				Mods.set("armorhud", "damageDisplay", "Percent");
				server(mc, item("armor.chest", "minecraft:air"), item("armor.head", "minecraft:diamond_helmet"));   // unworn: 100%, no bar
				break;
			case 6:
				Mods.set("armorhud", "damageDisplay", "Value");
				mc.setScreen(new HudEditorScreen());
				break;
			case 7:
				mc.setScreen(new OriginModMenuScreen(null, "armorhud"));
				break;
			case 8:
				mc.setScreen(new OriginModMenuScreen(null, "shieldtint"));
				break;
			case 9:
				mc.setScreen(null);
				server(mc, item("weapon.mainhand", "minecraft:shield"), item("weapon.offhand", "minecraft:shield{BlockEntityTag:{Base:11,"
						+ "Patterns:[{Pattern:\"cre\",Color:0}]},Enchantments:[{id:\"minecraft:unbreaking\",lvl:1s}]}"));
				breakOwn(mc);
				break;
			case 10:
				mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				breakOwn(mc);
				break;
			case 11:
				return 9000;   // longer than the 100 ticks a shield is out for
			case 12:
				mc.options.setCameraType(CameraType.FIRST_PERSON);
				ItemStack patterned = mc.player.getOffhandItem().copy();
				OriginDevWorld.oldAnimItems(mc, false, false);
				broken = player(mc, -7101, "Knocked", -1.2, patterned);
				fine = player(mc, -7102, "Working", 1.2, patterned.copy());
				broken.handleEntityEvent((byte) 30);
				break;
			case 13:
				// past the settle time by now: a raised shield means it works again
				broken.raise();
				OriginDevWorld.log("[dev-shots] raised again " + broken.tickCount + " ticks in, using " + broken.isUsingItem());
				return 1000;
			default:
				if (match == 0) {
					remove(mc, broken);
					remove(mc, fine);
					broken = fine = null;
				}
				if (match <= MATCH.length && matchStep(mc, dir)) {
					return 2000;
				}
				match = MATCH.length + 1;
				if (moveStep(mc, dir)) {
					return 2000;
				}
				server(mc, "clear @a", "gamerule doDaylightCycle true");
				Mods.setOn("shieldtint", false);
				Mods.set("armorhud", "hotbarSlots", false);
				Mods.setOn("armorhud", oldArmorOn);
				Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", oldLimit);
				gui(mc, oldGuiScale);
				OriginDevWorld.log("[dev-shots] armor slots + shield tint shots done");
				return -1;
		}
		return 2500;
	}

	/** The strip against the hotbar: {shot, ground, sword in hand, what else}. "before" = the match switched off. */
	private static final String[][] MATCH = {
			{"grass_hand_before", "grass_block", "", "before"}, {"grass_hand", "grass_block", "", ""},
			{"grass_sword_before", "grass_block", "sword", "before"}, {"grass_sword", "grass_block", "sword", ""},
			{"snow_hand_before", "snow_block", "", "before"}, {"snow_hand", "snow_block", "", ""},
			{"snow_sword_before", "snow_block", "sword", "before"}, {"snow_sword", "snow_block", "sword", ""},
			{"snow_sword_midswing", "snow_block", "sword", "swing"}, {"snow_lefthanded", "snow_block", "sword", "left"},
			{"snow_f5", "snow_block", "sword", "f5"}, {"snow_clear_pack", "snow_block", "", "pack"},
			{"dark_hand_before", "deepslate", "", "before"}, {"dark_hand", "deepslate", "", ""},
			{"dark_sword_before", "deepslate", "sword", "before"}, {"dark_sword", "deepslate", "sword", ""}};
	private static final String CLEAR_PACK = "file/origin-dev-clear-hotbar";
	private static int match;

	/** One step of the colour shots: only a helmet worn, so three of the strip's cells are empty. False when done. */
	private static boolean matchStep(Minecraft mc, String dir) {
		if (match > 0) {
			OriginDevWorld.grab(mc, dir, "armorslots_match_" + MATCH[match - 1][0] + "_1920x1080.png");
			if (MATCH[match - 1][3].equals("pack")) {
				pack(mc, false);
			}
		}
		boolean end = match == MATCH.length;
		String[] s = end ? new String[]{"", "grass_block", "", ""} : MATCH[match++];
		ArmorSlotsHud.matchOff = s[3].equals("before");
		midSwing = s[3].equals("swing");
		mainHand(mc, s[3].equals("left") ? HumanoidArm.LEFT : HumanoidArm.RIGHT);
		mc.options.setCameraType(s[3].equals("f5") ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
		lookDown(mc, end ? 0f : 30f);   // flat ground behind the whole bottom row
		OriginDevWorld.oldAnimItems(mc, s[2].equals("sword"), false);
		boolean dark = s[1].equals("deepslate");   // a closed room with no light in it
		server(mc, item("armor.chest", "minecraft:air"), item("armor.legs", "minecraft:air"), item("armor.feet", "minecraft:air"),
				"execute at @p run fill ~-9 ~ ~-9 ~9 ~6 ~9 minecraft:air",
				"execute at @p run fill ~-9 ~-1 ~-9 ~9 " + (dark ? "~6 ~9 minecraft:deepslate hollow" : "~-1 ~9 minecraft:" + s[1]));
		if (s[3].equals("pack")) {
			clearHotbarPack(mc);
		}
		return !end;
	}

	/** The strip handled in Edit HUD with Cooldowns showing; GUI 3 is 640 wide, GUI 4 only 480. */
	private static final String[] MOVES = {"clicked_then_narrower", "nudged_cooldowns_above", "nudged_then_narrower", "dragged_back_down", "biggest"};
	private static int move;

	/** One step of those: even steps open Edit HUD, odd ones use the mouse in it; false when done. */
	private static boolean moveStep(Minecraft mc, String dir) {
		String id = ArmorSlotsHud.ID;
		ItemCooldowns cooldowns = mc.player.getCooldowns();
		int now = move++;
		if (now >= 2 && now <= 9 && now != 3 && now != 6 && now != 8) {
			OriginDevWorld.grab(mc, dir, "armorslots_" + MOVES[now == 2 ? 0 : now == 4 ? 1 : now == 5 ? 2 : now == 7 ? 3 : 4] + "_1920x1080.png");
		}
		switch (now) {
			case 0:
				server(mc, item("armor.chest", "minecraft:diamond_chestplate{Damage:150}"),
						item("armor.legs", "minecraft:diamond_leggings{Damage:330}"));
				cooldowns.addCooldown(Items.ENDER_PEARL, 1200);
				cooldowns.addCooldown(Items.CHORUS_FRUIT, 1200);
				gui(mc, 3);
				mc.setScreen(new HudEditorScreen());
				break;
			case 1:
				drag(mc, 41, 20, 0, 0);
				stored("click without moving", id);
				drag(mc, 41, 20, 1, 1);
				stored("1 px jitter", id);
				mc.setScreen(null);
				gui(mc, 4);
				break;
			case 2:
				gui(mc, 3);
				mc.setScreen(new HudEditorScreen());
				break;
			case 3:
				drag(mc, 41, 20, 12, -9);
				stored("nudged 12 right, 9 up", id);
				mc.setScreen(null);
				break;
			case 4:
				gui(mc, 4);
				break;
			case 5:
			case 7:
				mc.setScreen(new HudEditorScreen());
				break;
			case 6:
				drag(mc, 41, 20, 0, 60);
				stored("dragged to the bottom edge", id);
				mc.setScreen(null);
				break;
			case 8:
				resize(mc, id);
				mc.setScreen(null);
				break;
			case 9:
				ModsConfigAccess.resetHud(id);
				cooldowns.removeCooldown(Items.ENDER_PEARL);
				cooldowns.removeCooldown(Items.CHORUS_FRUIT);
				return false;
			default:
				return false;
		}
		return true;
	}

	private static void resize(Minecraft mc, String id) {
		// Esc with the resize handle (top right corner) held keeps the size; R resets the spot
		Screen editor = mc.screen;
		double[] at = box(mc);
		editor.mouseClicked(at[0] + at[2] + 2, at[1] - 2, 0);
		editor.mouseDragged(at[0] + at[2] + 32, at[1] - 22, 0, 30, -20);
		editor.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0);
		stored("Esc while resizing", id);
		mc.setScreen(editor);
		try {
			Field hovered = editor.getClass().getDeclaredField("hoveredId");   // the mouse isn't ours to move
			hovered.setAccessible(true);
			hovered.set(editor, id);
		} catch (ReflectiveOperationException e) {
			OriginDevWorld.log("[dev-shots] hoveredId: " + e);
		}
		editor.keyPressed(GLFW.GLFW_KEY_R, 0, 0);
		stored("R", id);
		// from the default spot, the handle pulled as far as it goes: the strip must not reach the hotbar
		at = box(mc);
		editor.mouseClicked(at[0] + at[2] + 2, at[1] - 2, 0);
		editor.mouseDragged(at[0] + at[2] + 302, at[1] - 202, 0, 300, -200);
		editor.mouseReleased(at[0] + at[2] + 302, at[1] - 202, 0);
		stored("biggest by handle at " + editor.width + " wide, box " + Arrays.toString(box(mc)), id);
		ModsConfigAccess.resetHud(id);
		for (int i = 0; i < 60; i++) {
			editor.mouseScrolled(at[0], at[1], 1);   // hoveredId is still the strip
		}
		stored("biggest by wheel, box " + Arrays.toString(box(mc)), id);
	}

	/** The strip's box now: x, y, w, h in GUI px. */
	private static double[] box(Minecraft mc) {
		for (HudElements.Element e : HudElements.ALL) {
			if (e.id().equals(ArmorSlotsHud.ID)) {
				HudPos pos = e.pos();
				int[] size = e.measure().apply(mc);
				double w = size[0] * pos.scale, h = size[1] * pos.scale;
				return new double[]{pos.x(mc.screen.width, w), pos.y(mc.screen.height, h), w, h};
			}
		}
		throw new IllegalStateException("no armor strip");
	}

	/** Presses the left button on the strip (px, py from its corner), moves by dx, dy if not 0, and lets go. */
	private static void drag(Minecraft mc, double px, double py, double dx, double dy) {
		double[] at = box(mc);
		double x = at[0] + px, y = at[1] + py;
		mc.screen.mouseClicked(x, y, 0);
		if (dx != 0 || dy != 0) {
			mc.screen.mouseDragged(x + dx, y + dy, 0, dx, dy);
		}
		mc.screen.mouseReleased(x + dx, y + dy, 0);
	}

	/** Logs the strip's stored spot, in memory and in the settings file. */
	private static void stored(String after, String id) {
		String file;
		try {
			com.google.gson.JsonObject json = new com.google.gson.JsonParser().parse(new String(Files.readAllBytes(
					net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("originclient-mods.json")),
					StandardCharsets.UTF_8)).getAsJsonObject();
			file = json.has("hud") && json.getAsJsonObject("hud").has(id) ? json.getAsJsonObject("hud").get(id).toString() : "none";
		} catch (Exception e) {
			file = e.toString();
		}
		OriginDevWorld.log("[dev-shots] strip after " + after + ": memory " + Arrays.toString(ModsConfigAccess.hud(id)) + ", file " + file);
	}

	/** Switches on a pack whose hotbar has nothing at all in its first two cells: no copied square may show there. */
	private static void clearHotbarPack(Minecraft mc) {
		try (InputStream in = mc.getResourceManager().open(new ResourceLocation("textures/gui/widgets.png"));
				NativeImage img = NativeImage.read(in)) {
			for (int x = 0; x < 182; x++) {
				for (int y = 0; y < 22; y++) {
					img.setPixelRGBA(x, y, x < 41 ? 0 : (x - 1) % 20 == 0 || y == 0 || y == 21 ? 0xFFFFFFFF : 0xBA201010);
				}
			}
			Path root = new File(mc.gameDirectory, "resourcepacks/origin-dev-clear-hotbar").toPath();
			Path art = root.resolve("assets/minecraft/textures/gui");
			Files.createDirectories(art);
			Files.write(root.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":9,\"description\":\"dev\"}}".getBytes(StandardCharsets.UTF_8));
			img.writeToFile(art.resolve("widgets.png"));
			pack(mc, true);
			OriginDevWorld.log("[dev-shots] clear hotbar pack on: " + mc.getResourcePackRepository().getSelectedIds());
		} catch (IOException e) {
			OriginDevWorld.log("[dev-shots] clear hotbar pack failed: " + e);
		}
	}

	private static void pack(Minecraft mc, boolean on) {
		mc.getResourcePackRepository().reload();
		List<String> ids = new ArrayList<>(mc.getResourcePackRepository().getSelectedIds());
		ids.remove(CLEAR_PACK);
		if (on) {
			ids.add(CLEAR_PACK);
		}
		mc.getResourcePackRepository().setSelected(ids);
		mc.reloadResourcePacks();
	}

	private static void gui(Minecraft mc, int scale) {
		mc.options.guiScale().set(scale);
		mc.resizeDisplay();
	}

	/** Runs commands on the server. */
	private static void server(Minecraft mc, String... commands) {
		IntegratedServer server = mc.getSingleplayerServer();
		server.execute(() -> {
			CommandSourceStack src = server.createCommandSourceStack().withSuppressedOutput();
			for (String c : commands) {
				server.getCommands().performPrefixedCommand(src, c);
			}
		});
	}

	/** Breaks the real player's shield the way an axe hit does, on the server. */
	private static void breakOwn(Minecraft mc) {
		IntegratedServer server = mc.getSingleplayerServer();
		UUID id = mc.player.getUUID();
		server.execute(() -> server.getPlayerList().getPlayer(id).disableShield(true));
	}

	private static final class DevPlayer extends RemotePlayer {
		DevPlayer(ClientLevel level, GameProfile profile) {
			super(level, profile, null);
		}

		/** The synced "using an item" flag, as the server sends it when a player raises a shield. */
		void raise() {
			setLivingEntityFlag(1, true);
		}
	}

	/** Another player, client side only, 3 blocks ahead, the front of the shield in its right hand to the camera. */
	private static DevPlayer player(Minecraft mc, int entityId, String name, double side, ItemStack shield) {
		DevPlayer p = new DevPlayer(mc.level, new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), name));
		float look = mc.player.getYRot();
		double yaw = Math.toRadians(look);
		double fx = -Math.sin(yaw), fz = Math.cos(yaw);
		float face = look + 90f;
		p.setId(entityId);
		p.moveTo(mc.player.getX() + fx * 3 - fz * side, mc.player.getY(), mc.player.getZ() + fz * 3 + fx * side, face, 0f);
		p.setYHeadRot(face);
		p.setYBodyRot(face);
		p.setItemInHand(InteractionHand.MAIN_HAND, shield);
		mc.level.addPlayer(entityId, p);
		return p;
	}

	// ---- what differs per version ----

	private static String item(String slot, String item) {
		return "item replace entity @a " + slot + " with " + item;
	}

	private static int guiScale(Minecraft mc) {
		return mc.options.guiScale().get();
	}

	private static void indicator(Minecraft mc, AttackIndicatorStatus where) {
		mc.options.attackIndicator().set(where);
	}

	private static void mainHand(Minecraft mc, HumanoidArm arm) {
		mc.options.mainHand().set(arm);
		mc.options.broadcastOptions();
	}

	private static void lookDown(Minecraft mc, float degrees) {
		mc.player.setXRot(degrees);
	}

	private static void remove(Minecraft mc, DevPlayer p) {
		mc.level.removeEntity(p.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
	}
}
