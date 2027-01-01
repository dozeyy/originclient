package com.origin.client.client;

import com.origin.client.client.hud.HudElements;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.mods.OldAnimations;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * DEV-ONLY (dev-shots set=oldanim): 1.7 Animations as strips of moments. A flat world on the integrated
 * server, the game slowed to {@link #TPS} ticks a second (/tick rate, both sides) so every tick gets drawn
 * under CI's software GL, real key presses (KeyMapping state), and one picture + one "[oldanim]" log line
 * per moment: use count, swing, and how far up the hand is. A case's tick 0 is the key press; the
 * picture named tNN is what was on screen between ticks NN and NN+1.
 */
final class OriginDevOldAnim {
	private OriginDevOldAnim() {
	}

	static final boolean ENABLED = "oldanim".equals(System.getenv("ORIGIN_SHOTS_SET"));
	private static final float TPS = 5F;
	private static final int SETTLE = 12;

	/** One strip: the items, what happens on each tick, which ticks are photographed, how long it runs. */
	private record Case(String name, boolean mod, Consumer<ServerPlayer> items, IntConsumer act, int len, int... shots) {
	}

	private static final List<Case> CASES = new ArrayList<>();

	static {
		Minecraft mc = Minecraft.getInstance();
		IntConsumer hold = t -> use(mc, t < 44);                  // one whole bite, and the start of the next
		IntConsumer none = t -> {
		};
		for (boolean mod : new boolean[]{true, false}) {
			add("eat", mod, main(Items.COOKED_BEEF, 8), hold, 50, 0, 1, 2, 3, 4, 8, 16, 24, 30, 31, 32, 33, 34, 35, 36, 37, 46);
			add("bow", mod, p -> {
				hands(p, new ItemStack(Items.BOW), ItemStack.EMPTY);
				p.getInventory().setItem(9, new ItemStack(Items.ARROW, 16));
			}, t -> use(mc, t < 24), 32, 0, 1, 2, 3, 4, 10, 22, 25, 26, 27, 28);
			add("rod", mod, main(Items.FISHING_ROD, 1), t -> use(mc, t == 0 || t == 14), 22, 0, 1, 2, 3, 4, 10, 15, 16, 17, 18);
			add("hit", mod, p -> {
				hands(p, new ItemStack(Items.IRON_SWORD), ItemStack.EMPTY);
				cow(p, true);
			}, t -> {
				if (t == 0) {
					click(mc);
				}
			}, 14, 0, 1, 2, 3, 4, 5, 6, 7, 8, 10);
		}
		// What a real server sends while you hold an item: the same slot again with one more damage, or one fewer.
		add("slotdamage", true, main(Items.IRON_SWORD, 1), t -> {
			if (t == 0) {
				server(mc, p -> p.getMainHandItem().setDamageValue(5));
			}
		}, 10, 0, 1, 2, 3, 4, 5, 6, 7);
		add("slotcount", true, main(Items.COOKED_BEEF, 8), t -> {
			if (t == 0) {
				server(mc, p -> p.getMainHandItem().shrink(1));
			}
		}, 10, 0, 1, 2, 3, 4, 5, 6, 7);
		add("eatclick", true, main(Items.COOKED_BEEF, 8), t -> {
			use(mc, t < 24);
			if (t == 10) {
				click(mc);
			}
		}, 28, 10, 11, 12, 13, 14, 15, 16, 17);
		add("eatmine", true, p -> {
			hands(p, new ItemStack(Items.COOKED_BEEF, 8), ItemStack.EMPTY);
			p.connection.teleport(p.getX(), p.getY(), p.getZ(), 0F, 70F);
		}, t -> {
			use(mc, t < 24);
			mine(mc, t >= 8 && t < 20);
		}, 28, 7, 10, 11, 12, 13, 14, 15);
		add("eatoff", true, p -> hands(p, new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.GOLDEN_APPLE, 4)),
				hold, 46, 0, 1, 2, 3, 4, 16, 31, 32, 33, 34, 35, 36);
		add("eatleft", true, main(Items.GOLDEN_APPLE, 4), hold, 46, 0, 1, 2, 3, 4, 16, 31, 32, 33, 34, 35, 36);
		add("eatkelp", true, main(Items.DRIED_KELP, 8), t -> use(mc, t < 22), 28, 0, 1, 2, 3, 8, 15, 16, 17, 18, 19);
		add("eatslow", true, p -> hands(p, custom(3F), ItemStack.EMPTY), t -> use(mc, t < 66), 70, 1, 2, 3, 20, 40, 59, 60, 61, 62, 63);
		add("drinkhoney", true, main(Items.HONEY_BOTTLE, 1), t -> use(mc, t < 44), 50, 0, 1, 2, 3, 10, 20, 39, 40, 41, 42, 43, 44);
		add("drinkmilk", true, main(Items.MILK_BUCKET, 1), t -> use(mc, t < 34), 40, 0, 1, 2, 3, 16, 31, 32, 33, 34, 36);
		add("drinkpotion", true, main(Items.POTION, 1), t -> use(mc, t < 34), 40, 0, 1, 2, 3, 16, 31, 32, 33, 34, 36);
		add("swordblock", true, main(Items.DIAMOND_SWORD, 1), t -> {
			use(mc, t < 20);
			if (t == 8) {
				click(mc);
			}
		}, 26, 0, 1, 2, 3, 8, 9, 10, 11, 12, 13, 14, 21, 22);
		add("f5block", true, main(Items.DIAMOND_SWORD, 1), t -> use(mc, t < 10), 14, 0, 6);
		add("f5eat", true, main(Items.COOKED_BEEF, 8), t -> use(mc, t < 24), 28, 0, 1, 2, 3, 16);
		for (boolean mod : new boolean[]{true, false}) {
			add("f5hurt", mod, p -> armor(p, false), t -> hurt(mc, t), 10, 0, 3, 4);
			add("f5hurtfoil", mod, p -> armor(p, true), t -> hurt(mc, t), 10, 3);
			add("shield", mod, p -> hands(p, new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.SHIELD)),
					t -> use(mc, t < 10), 14, 0, 1, 2, 3, 8);
		}
		add("sneak", true, main(Items.DIAMOND_SWORD, 1), t -> mc.options.keyShift.setDown(t < 10), 16, 0, 1, 2, 3, 10, 11, 12);
		for (boolean mod : new boolean[]{true, false}) {
			for (Item i : new Item[]{Items.DIAMOND_SWORD, Items.IRON_PICKAXE, Items.COOKED_BEEF, Items.STICK, Items.CARROT_ON_A_STICK}) {
				add("idle_" + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).getPath(), mod, main(i, 1), none, 2, 0);
			}
		}
	}

	private static void add(String name, boolean mod, Consumer<ServerPlayer> items, IntConsumer act, int len, int... shots) {
		CASES.add(new Case(name, mod, items, act, len, shots));
	}

	private static Consumer<ServerPlayer> main(Item item, int count) {
		return p -> hands(p, new ItemStack(item, count), ItemStack.EMPTY);
	}

	private static void armor(net.minecraft.server.level.ServerPlayer p, boolean foil) {
		hands(p, ItemStack.EMPTY, ItemStack.EMPTY);
		ItemStack chest = new ItemStack(Items.DIAMOND_CHESTPLATE), legs = new ItemStack(Items.DIAMOND_LEGGINGS);
		if (foil) {
			chest.set(net.minecraft.core.component.DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			legs.set(net.minecraft.core.component.DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
		}
		p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, chest);
		p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, legs);
	}

	private static void hurt(Minecraft mc, int t) {
		if (t == 0) {
			server(mc, p -> p.hurt(p.damageSources().generic(), 1F));
		}
	}

	private static void hands(ServerPlayer p, ItemStack main, ItemStack off) {
		p.setItemInHand(InteractionHand.MAIN_HAND, main);
		p.setItemInHand(InteractionHand.OFF_HAND, off);
	}

	/** Food with its own eating time, the way a server's custom item sets it. */
	private static ItemStack custom(float seconds) {
		ItemStack s = new ItemStack(Items.COOKED_BEEF, 8);
		s.set(DataComponents.FOOD, new FoodProperties(1, 0.1F, true, seconds, Optional.empty(), List.of()));
		return s;
	}

	/** A cow that stands still two blocks ahead to be hit (or the last one is removed). */
	private static void cow(ServerPlayer p, boolean spawn) {
		p.serverLevel().getEntitiesOfClass(net.minecraft.world.entity.animal.Cow.class, p.getBoundingBox().inflate(16))
				.forEach(net.minecraft.world.entity.Entity::discard);
		if (spawn) {
			var c = net.minecraft.world.entity.EntityType.COW.create(p.serverLevel());
			c.setNoAi(true);
			c.moveTo(p.getX(), p.getY(), p.getZ() + 2.2, 90F, 0F);
			p.serverLevel().addFreshEntity(c);
		}
	}

	private static void server(Minecraft mc, Consumer<ServerPlayer> job) {
		var server = mc.getSingleplayerServer();
		java.util.UUID id = mc.player.getUUID();
		server.execute(() -> {
			ServerPlayer p = server.getPlayerList().getPlayer(id);
			if (p != null) {
				job.accept(p);
			}
		});
	}

	// ---- keys: the same KeyMapping state the mouse handler sets ----

	private static void use(Minecraft mc, boolean down) {
		mc.options.keyUse.setDown(down);
	}

	private static void click(Minecraft mc) {
		KeyMapping.click(mc.options.keyAttack.getDefaultKey());
	}

	/** Attack held. Minecraft only mines with the mouse grabbed, which Xvfb's never-focused window can't do by itself. */
	private static void mine(Minecraft mc, boolean down) {
		mc.options.keyAttack.setDown(down);
		try {
			Field f = net.minecraft.client.MouseHandler.class.getDeclaredField("mouseGrabbed");
			f.setAccessible(true);
			f.setBoolean(mc.mouseHandler, down);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// ---- the run ----

	private static int step = 0;     // 0 open the world, 1 wait for it, 2 run the cases, 3 over
	private static int index = 0, t = -SETTLE, shots = 0;
	private static long from = 0, passes = 0;
	private static String last = "";

	static void tick(Minecraft mc, String dir) {
		try {
			switch (step) {
				case 0 -> open(mc);
				case 1 -> waitForWorld(mc);
				case 2 -> run(mc, dir);
				default -> {
				}
			}
		} catch (Throwable e) {
			com.origin.client.OriginClient.LOGGER.error("[oldanim] case {} tick {} failed", index, t, e);
			step = 3;
			mc.stop();   // no done line: check_shots.py fails the run
		}
	}

	private static void open(Minecraft mc) {
		mc.options.pauseOnLostFocus = false;
		mc.options.renderDistance().set(2);
		mc.options.bobView().set(false);
		mc.options.guiScale().set(1);
		Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);
		mc.getWindow().setWindowed(640, 360);
		mc.resizeDisplay();
		var settings = new net.minecraft.world.level.LevelSettings("Origin Old Animations",
				net.minecraft.world.level.GameType.SURVIVAL, false, net.minecraft.world.Difficulty.PEACEFUL, true,
				new net.minecraft.world.level.GameRules(), net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
		mc.createWorldOpenFlows().createFreshLevel("origin-oldanim", settings,
				new net.minecraft.world.level.levelgen.WorldOptions(20270101L, false, false), ra -> ra
						.registryOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET)
						.getHolderOrThrow(net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT)
						.value().createWorldDimensions(), new TitleScreen());
		from = System.currentTimeMillis();
		step = 1;
	}

	private static void waitForWorld(Minecraft mc) {
		if (mc.level == null || mc.player == null || mc.screen != null || HudElements.passes < 60) {
			if (System.currentTimeMillis() - from > 240_000) {
				throw new IllegalStateException("world not playable after 240 s, screen " + mc.screen);
			}
			return;
		}
		String missing = OldAnimations.missingHooks();
		com.origin.client.OriginClient.LOGGER.info("[oldanim] hooks: {} of {} applied{}", OldAnimations.HOOKS.length
				- (missing.isEmpty() ? 0 : missing.split(", ").length), OldAnimations.HOOKS.length, missing.isEmpty() ? "" : ", MISSING " + missing);
		if (!missing.isEmpty()) {
			throw new IllegalStateException("hooks not applied: " + missing);
		}
		server(mc, p -> p.server.tickRateManager().setTickRate(TPS));
		step = 2;
	}

	private static void run(Minecraft mc, String dir) throws ReflectiveOperationException {
		if (index >= CASES.size()) {
			com.origin.client.OriginClient.LOGGER.info("[dev-shots] done — {} shots in {}", shots, dir);
			step = 3;
			mc.stop();
			return;
		}
		Case c = CASES.get(index);
		String id = c.name + (c.mod ? "" : "_modoff");
		if (t == -SETTLE) {
			Mods.setOn(OldAnimations.MOD, c.mod);
			mc.options.setCameraType(c.name.startsWith("f5") ? CameraType.THIRD_PERSON_FRONT : CameraType.FIRST_PERSON);
			mc.options.mainHand().set(c.name.equals("eatleft") ? HumanoidArm.LEFT : HumanoidArm.RIGHT);
			mc.options.broadcastOptions();
			server(mc, p -> {
				cow(p, false);
				p.getInventory().clearContent();
				p.getFoodData().setFoodLevel(6);
				p.connection.teleport(p.getX(), p.getY(), p.getZ(), 0F, 0F);
				c.items.accept(p);
			});
		}
		// What is on the screen now was drawn from the previous tick's state: picture + that tick's log line.
		if (t > 0) {
			for (int s : c.shots) {
				if (s == t - 1) {
					String name = String.format("%s_t%02d.png", id, s);
					com.origin.client.OriginClient.LOGGER.info("[oldanim] {}{}", last, HudElements.passes == passes ? " STALE (no frame drawn)" : "");
					OriginDevWorld.grab(mc, dir, name);
					shots++;
				}
			}
		}
		last = id + String.format(" t%02d ", t) + state(mc);
		passes = HudElements.passes;
		if (t >= 0) {
			c.act.accept(t);
		}
		if (++t > c.len) {
			use(mc, false);
			mine(mc, false);
			mc.options.keyShift.setDown(false);
			index++;
			t = -SETTLE;
		}
	}

	private static String state(Minecraft mc) throws ReflectiveOperationException {
		var p = mc.player;
		ItemInHandRenderer r = mc.gameRenderer.itemInHandRenderer;
		return String.format(java.util.Locale.ROOT,
				"item=%s using=%s left=%d swing=%.2f main=%.2f->%.2f off=%.2f->%.2f eye=%.2f",
				p.getMainHandItem(), p.isUsingItem() ? p.getUsedItemHand() : "no", p.getUseItemRemainingTicks(), p.getAttackAnim(1F),
				height(r, "oMainHandHeight"), height(r, "mainHandHeight"), height(r, "oOffHandHeight"), height(r, "offHandHeight"),
				mc.gameRenderer.getMainCamera().getPosition().y - p.getY());
	}

	/** Dev-only run (Mojang names), so plain reflection is enough. */
	private static float height(ItemInHandRenderer r, String field) throws ReflectiveOperationException {
		Field f = ItemInHandRenderer.class.getDeclaredField(field);
		f.setAccessible(true);
		return f.getFloat(r);
	}
}
