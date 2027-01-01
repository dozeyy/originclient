package com.origin.client.client;

import com.origin.client.client.mods.Mods;
import com.origin.client.client.mods.OldAnimations;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.renderer.ItemRenderer;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C0APacketAnimation;
import net.minecraft.network.play.server.S0BPacketAnimation;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.DamageSource;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * DEV-ONLY film strips of 1.7 Animations (dev-shots.yml set=oldanim): each animation as one PNG of moments,
 * with the mod on and with it off, in a flat survival world on the integrated server.
 *
 * The player is driven only through key state (KeyBinding), the way the mouse does it, so the real use path
 * runs: runTick -> rightClickMouse -> the server finishing the bite -> its status and slot packets.
 * {@link Lag} holds the server's packets back, as a real server's delay does.
 * Every tick of a strip logs one "[oldanim]" line (use count, swing, equip, held and drawn stack), and a
 * strip's pixels are kept in memory until it ends: writing PNGs in between would make the game skip ticks.
 */
final class OriginDevOldAnim {
	private OriginDevOldAnim() {
	}

	private interface Script {
		void at(Minecraft mc, int t);
	}

	private static final class Scene {
		final String name;
		final boolean on;
		final ItemStack held;
		final int[] shots;
		final Script script;
		int lagMs, view;
		float pitch = -15F;
		boolean armor, pig;

		Scene(String name, boolean on, ItemStack held, int[] shots, Script script) {
			this.name = name + (on ? "_on" : "_off");
			this.on = on;
			this.held = held;
			this.shots = shots;
			this.script = script;
		}
	}

	private static final int W = 640, H = 360, TILE_W = 400, TILE_H = 225, COLS = 5;
	private static final int SETTLE = 30;
	private static final List<Scene> SCENES = new ArrayList<Scene>();
	private static final List<byte[]> FRAMES = new ArrayList<byte[]>();
	private static final ByteBuffer PIXELS = BufferUtils.createByteBuffer(W * H * 3);

	private static int state = 0, scene = 0, t = 0, written = 0;
	private static long from;
	private static String label;          // non-null = the next rendered frame is a moment of the strip
	private static volatile int lagMs = 0;
	private static int clicks = 0;                    // left clicks the script made in this strip
	private static volatile int swingPackets = 0;     // arm swings the server was told about in this strip

	// ---- what gets filmed ----

	private static void use(Minecraft mc, boolean down) {
		KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), down);
		if (down) {
			KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
		}
	}

	private static void attack(Minecraft mc, boolean down) {
		KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), down);
		if (down) {
			clicks++;
			KeyBinding.onTick(mc.gameSettings.keyBindAttack.getKeyCode());
		}
	}

	/** Use and attack each held from one tick to another. */
	private static Script both(final int use, final int attackFrom, final int attackTo) {
		return (mc, k) -> {
			if (k == use) use(mc, true);
			if (k == attackFrom) attack(mc, true);
			if (k == attackTo) attack(mc, false);
		};
	}

	private static int[] ticks(int... fromTo) {
		List<Integer> l = new ArrayList<Integer>();
		for (int i = 0; i < fromTo.length; i += 2) {
			for (int k = fromTo[i]; k <= fromTo[i + 1]; k++) {
				l.add(k);
			}
		}
		int[] out = new int[l.size()];
		for (int i = 0; i < out.length; i++) {
			out[i] = l.get(i);
		}
		return out;
	}

	private static Scene add(String name, boolean on, ItemStack held, int[] shots, Script script) {
		Scene s = new Scene(name, on, held, shots, script);
		SCENES.add(s);
		return s;
	}

	private static void build() {
		final Script hold = (mc, k) -> {
			if (k == 0) use(mc, true);
		};
		final Script holdAndClick = (mc, k) -> {
			if (k == 0) use(mc, true);
			if (k == 8) attack(mc, true);
			if (k == 9) attack(mc, false);
		};
		final Script holdBoth = (mc, k) -> {
			if (k == 0) use(mc, true);
			if (k == 8) attack(mc, true);
			if (k == 24) attack(mc, false);
		};
		final Script shoot = (mc, k) -> {
			if (k == 0 || k == 34) use(mc, true);
			if (k == 24 || k == 58) use(mc, false);
		};
		final Script swing = (mc, k) -> {
			if (k == 2) attack(mc, true);
			if (k == 3) attack(mc, false);
		};
		final int[] bite = ticks(1, 4, 9, 9, 17, 17, 25, 25, 29, 40, 62, 76);
		for (boolean on : new boolean[]{true, false}) {
			ItemStack apple = new ItemStack(Items.golden_apple, 16);
			add("eat", on, apple, bite, hold);
			add("eat_lag200", on, apple, bite, hold).lagMs = 200;
			add("eat_lag300", on, apple, bite, hold).lagMs = 300;
			add("eat_click_air", on, apple, ticks(6, 17), holdAndClick);
			add("eat_hold_block", on, apple, ticks(6, 20), holdBoth).pitch = 60F;
			if (on) {
				// Will's rule (2027-01-01): eating swings only while left click is clicked or held
				add("eat_no_click_at_block", on, apple, bite, hold).pitch = 60F;
				// swings that were running, or that something else starts, without a left click in the bite
				add("eat_after_hit_0", on, apple, ticks(3, 14), (mc, k) -> {
					if (k == 2) {
						attack(mc, true);
						attack(mc, false);   // down and up between two ticks: only the queued click is left
						use(mc, true);
					}
				});
				add("eat_after_mining", on, apple, ticks(8, 19), both(9, 0, 8)).pitch = 60F;
				add("eat_after_place", on, apple, ticks(2, 13), (mc, k) -> {
					if (k == 0) mc.thePlayer.inventory.currentItem = 2;
					if (k == 2 || k == 4) use(mc, true);
					if (k == 3) {
						use(mc, false);
						mc.thePlayer.inventory.currentItem = 0;
					}
				}).pitch = 60F;
				add("eat_after_place_held", on, apple, ticks(2, 13), (mc, k) -> {
					if (k == 0) mc.thePlayer.inventory.currentItem = 2;
					if (k == 2) use(mc, true);
					if (k == 4) mc.thePlayer.inventory.currentItem = 0;
				}).pitch = 60F;
				add("eat_server_swing", on, apple, ticks(6, 17), (mc, k) -> {
					if (k == 0) use(mc, true);
					if (k == 8) server(mc, sp -> sp.playerNetServerHandler.sendPacket(new S0BPacketAnimation(sp, 0)));
				});
				add("eat_after_hit_1", on, apple, ticks(3, 14), both(3, 2, 3));
				add("eat_after_hit_2", on, apple, ticks(3, 14), both(4, 2, 3));
				add("eat_hold_air", on, apple, ticks(6, 20, 26, 35), both(0, 8, 26));
				add("eat_hold_from_before", on, apple, ticks(1, 20), both(4, 0, 18));
				Scene m = add("eat_hold_mob", on, apple, ticks(6, 20), both(0, 8, 24));
				m.pitch = 32F;
				m.pig = true;
				add("eat_hold_second_bite", on, apple, ticks(28, 47), both(0, 20, 44));
				add("eat_hold_lag200", on, apple, ticks(28, 47), both(0, 20, 44)).lagMs = 200;
				add("eat_after_screen", on, apple, ticks(3, 17), (mc, k) -> {
					if (k == 2) attack(mc, true);
					if (k == 4) mc.displayGuiScreen(new GuiChat());   // step() closes it; the button never came up
					if (k == 6) use(mc, true);
				});
				add("drink_hold_air", on, new ItemStack(Items.potionitem, 1, 8193), ticks(6, 20), both(0, 8, 24));
			}
			add("eat_bread", on, new ItemStack(Items.bread, 8), ticks(1, 3, 17, 17, 29, 38), hold);
			add("drink_potion", on, new ItemStack(Items.potionitem, 1, 8193), ticks(1, 3, 17, 17, 29, 38), hold);
			add("drink_milk", on, new ItemStack(Items.milk_bucket), ticks(1, 3, 17, 17, 29, 38), hold);
			add("bow", on, new ItemStack(Items.bow), ticks(1, 3, 10, 10, 20, 30, 55, 65), shoot);
			add("bow_click", on, new ItemStack(Items.bow), ticks(7, 16), holdAndClick);
			add("sword_block_hit", on, new ItemStack(Items.diamond_sword), ticks(4, 4, 7, 16), holdAndClick);
			Object[][] held = {{"sword", Items.diamond_sword}, {"pickaxe", Items.iron_pickaxe}, {"bread", Items.bread},
					{"apple", Items.golden_apple}, {"stick", Items.stick}, {"carrot_stick", Items.carrot_on_a_stick},
					{"bow", Items.bow}, {"potion", Items.potionitem}};
			for (Object[] h : held) {
				add("idle_" + h[0], on, new ItemStack((net.minecraft.item.Item) h[1]), ticks(1, 1, 4, 7), swing);
			}
			add("idle_block", on, new ItemStack(Blocks.wool), ticks(1, 1, 4, 7), swing);
			add("rod_cast", on, new ItemStack(Items.fishing_rod), ticks(1, 1, 3, 10), (mc, k) -> {
				if (k == 2) use(mc, true);
				if (k == 3) use(mc, false);
			});
			// switching slots: the hand still goes down and up
			add("switch_item", on, new ItemStack(Items.diamond_sword), ticks(1, 10), (mc, k) -> {
				if (k == 2) mc.thePlayer.inventory.currentItem = 1;
			});
			// a server handing over one more of what is held (a generator, a pickup)
			add("count_up", on, apple, ticks(1, 12), (mc, k) -> {
				if (k == 2) server(mc, sp -> sp.inventory.getStackInSlot(0).stackSize++);
			});
			Scene s = add("f5_block", on, new ItemStack(Items.diamond_sword), ticks(4, 4, 7, 12), holdAndClick);
			s.view = 2;
			s.pitch = 0F;
			s = add("f5back_block", on, new ItemStack(Items.diamond_sword), ticks(4, 5), hold);
			s.view = 1;
			s.pitch = 10F;
			s = add("f5_eat", on, apple, ticks(4, 4, 7, 12), holdAndClick);
			s.view = 2;
			s.pitch = 0F;
			s = add("f5_bow", on, new ItemStack(Items.bow), ticks(4, 4, 20, 20), hold);
			s.view = 2;
			s.pitch = 0F;
			s = add("f5_red_armor", on, new ItemStack(Items.diamond_sword), ticks(1, 12), (mc, k) -> {
				if (k == 2) server(mc, sp -> sp.attackEntityFrom(DamageSource.generic, 2F));
			});
			s.view = 2;
			s.pitch = 0F;
			s.armor = true;
			add("sneak", on, new ItemStack(Items.diamond_sword), ticks(1, 7), (mc, k) -> {
				if (k == 2) KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), true);
			});
		}
	}

	// ---- the run ----

	static void tick(Minecraft mc, String dir) {
		try {
			step(mc, dir);
		} catch (Throwable e) {
			com.origin.client.OriginClient.LOGGER.warn("[dev-shots] step {} failed", scene, e);
			mc.shutdown();
			state = 9;
		}
	}

	private static void step(Minecraft mc, String dir) throws Exception {
		if (state == 0) {
			build();
			mc.gameSettings.pauseOnLostFocus = false;
			mc.gameSettings.guiScale = 2;
			mc.gameSettings.renderDistanceChunks = 2;
			Mods.set(Mods.PERFORMANCE_ID, "limitUnfocusedFps", false);
			OriginDevShots.resizeWindow(mc, W, H);
			MinecraftForge.EVENT_BUS.register(new Frames());
			state = 1;
			mc.launchIntegratedServer("OriginOldAnim-" + System.currentTimeMillis(), "Origin Old Anim",
					new WorldSettings(20261027L, WorldSettings.GameType.SURVIVAL, false, false, WorldType.FLAT));
			return;
		}
		if (state == 9 || mc.theWorld == null || mc.thePlayer == null) {
			return;
		}
		if (mc.currentScreen != null) {
			if (state == 2) {
				log("t=" + t + " a screen was open: " + mc.currentScreen.getClass().getSimpleName());
			}
			mc.displayGuiScreen(null);
		}
		if (state == 1) {
			if (from == 0) {
				from = System.currentTimeMillis();
				mc.getNetHandler().getNetworkManager().channel().pipeline().addBefore("packet_handler", "origin_dev_lag", new Lag());
				String missing = OldAnimations.missingHooks();
				if (!missing.isEmpty()) {
					com.origin.client.OriginClient.LOGGER.error("[origin-smoke] in-world: FAIL 1.7 Animations hooks not applied: " + missing);
				}
				log("hooks missing: '" + missing + "'");
			}
			if (System.currentTimeMillis() - from > 8000) {   // spawn chunks drawn
				state = 2;
				t = -SETTLE;
			}
			return;
		}
		Scene s = SCENES.get(scene);
		if (t == -SETTLE) {
			lagMs = 0;
			Mods.setOn(OldAnimations.MOD, s.on);
			setUp(mc, s);
		}
		if (t == -5) {
			lagMs = s.lagMs;
			clicks = 0;
			swingPackets = 0;
			mc.thePlayer.rotationYaw = 0F;
			mc.thePlayer.rotationPitch = s.pitch;
			mc.gameSettings.fovSetting = s.view == 0 ? 70F : 30F;   // third person: closer to the player
			mc.gameSettings.thirdPersonView = s.view;
		}
		if (t > -5) {
			mc.inGameHasFocus = true;   // Xvfb never focuses the window; holding attack asks for it
			log(s.name + " t=" + t + " " + describe(mc));
		}
		for (int k : s.shots) {
			if (k == t) {
				if (label != null) {
					log(s.name + " t=" + t + " the moment before was never drawn (two ticks in one frame)");
				}
				label = "t" + t + " " + shortState(mc);
			}
		}
		if (t >= 0) {
			s.script.at(mc, t);   // key changes here are read by the next tick, like a mouse event between two
		}
		t++;
		if (t > s.shots[s.shots.length - 1] + 2) {
			write(dir, s.name);
			releaseAll(mc);
			scene++;
			t = -SETTLE;
			if (scene == SCENES.size()) {
				state = 9;
				com.origin.client.OriginClient.LOGGER.info("[dev-shots] done — {} shots in {}", written, dir);
				mc.shutdown();
			}
		}
	}

	private static void releaseAll(Minecraft mc) {
		use(mc, false);
		attack(mc, false);
		KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), false);
		mc.gameSettings.thirdPersonView = 0;
	}

	private interface OnServer {
		void run(EntityPlayerMP sp);
	}

	private static void server(Minecraft mc, final OnServer what) {
		final IntegratedServer server = mc.getIntegratedServer();
		final java.util.UUID id = mc.thePlayer.getUniqueID();
		server.addScheduledTask(() -> {
			EntityPlayerMP sp = server.getConfigurationManager().getPlayerByUUID(id);
			if (sp != null) {
				what.run(sp);
			}
		});
	}

	private static void setUp(Minecraft mc, final Scene s) {
		mc.thePlayer.inventory.currentItem = 0;
		server(mc, sp -> {
			sp.mcServer.getCommandManager().executeCommand(sp.mcServer, "time set 6000");
			sp.mcServer.getCommandManager().executeCommand(sp.mcServer, "difficulty peaceful");   // no slimes in the shot
			sp.mcServer.getCommandManager().executeCommand(sp.mcServer, "kill @e[type=Pig]");
			sp.mcServer.getCommandManager().executeCommand(sp.mcServer, String.format(java.util.Locale.ROOT,
					"fill %1$d %2$d %3$d %4$d %5$d %6$d air", (int) Math.floor(sp.posX) - 3, (int) Math.floor(sp.posY),
					(int) Math.floor(sp.posZ) - 3, (int) Math.floor(sp.posX) + 3, (int) Math.floor(sp.posY) + 3, (int) Math.floor(sp.posZ) + 3));
			if (s.pig) {
				sp.mcServer.getCommandManager().executeCommand(sp.mcServer, String.format(java.util.Locale.ROOT,
						"summon Pig %.2f %.2f %.2f {NoAI:1,Silent:1}", sp.posX, sp.posY, sp.posZ + 2.0));
			}
			sp.clearItemInUse();
			sp.clearActivePotions();
			sp.inventory.clear();
			sp.inventory.setInventorySlotContents(0, s.held.copy());
			sp.inventory.setInventorySlotContents(20, new ItemStack(Items.arrow, 64));
			sp.inventory.setInventorySlotContents(1, new ItemStack(Items.iron_sword));
			sp.inventory.setInventorySlotContents(2, new ItemStack(Blocks.wool, 16));
			if (s.armor) {
				sp.inventory.armorInventory[3] = new ItemStack(Items.iron_helmet);
				sp.inventory.armorInventory[2] = new ItemStack(Items.iron_chestplate);
				sp.inventory.armorInventory[1] = new ItemStack(Items.iron_leggings);
				sp.inventory.armorInventory[0] = new ItemStack(Items.iron_boots);
			}
			sp.setHealth(20F);
			sp.hurtResistantTime = 0;
			sp.getFoodStats().setFoodLevel(4);
		});
	}

	// ---- one moment in words ----

	private static String shortState(Minecraft mc) {
		EntityPlayerSP p = mc.thePlayer;
		return "use" + p.getItemInUseCount() + " sw" + p.swingProgressInt + " eq" + String.format("%.1f", equip(mc));
	}

	private static String describe(Minecraft mc) {
		EntityPlayerSP p = mc.thePlayer;
		ItemStack drawn = ReflectionHelper.getPrivateValue(ItemRenderer.class, mc.getItemRenderer(), "itemToRender", "field_78453_b");
		ItemStack inHand = p.getHeldItem();
		return "using=" + p.isUsingItem() + " use=" + p.getItemInUseCount() + " swinging=" + p.isSwingInProgress
				+ " swing=" + p.swingProgressInt + " equip=" + String.format("%.2f", equip(mc)) + " pose=" + OldAnimations.pose(p, drawn)
				+ " held=" + inHand + " drawn=" + drawn + (drawn == inHand ? " (same stack)" : " (another stack)")
				+ " attack=" + (mc.gameSettings.keyBindAttack.isKeyDown() ? "down" : "up") + " clicks=" + clicks
				+ " foodSwing=" + (OldAnimations.pose(p, drawn) == OldAnimations.EAT ? String.format("%.2f", p.getSwingProgress(1F)) : "-")
				+ " swingPackets=" + swingPackets
				+ " over=" + (mc.objectMouseOver == null ? null : mc.objectMouseOver.typeOfHit)
				+ " eye=" + p.getEyeHeight() + " hurt=" + p.hurtTime;
	}

	private static float equip(Minecraft mc) {
		return ReflectionHelper.<Float, ItemRenderer>getPrivateValue(ItemRenderer.class, mc.getItemRenderer(), "equippedProgress", "field_78454_c");
	}

	private static void log(String msg) {
		com.origin.client.OriginClient.LOGGER.info("[oldanim] " + msg);
	}

	// ---- frames and strips ----

	/** Reads the finished frame (still bound, before it goes to the window) when a moment is due. */
	public static final class Frames {
		@SubscribeEvent(priority = EventPriority.LOWEST)
		public void onRenderTick(TickEvent.RenderTickEvent e) {
			if (e.phase != TickEvent.Phase.END || label == null) {
				return;
			}
			Minecraft mc = Minecraft.getMinecraft();
			mc.entityRenderer.setupOverlayRendering();
			mc.fontRendererObj.drawStringWithShadow(label, 4, 4, 0xFFFF55);
			label = null;
			PIXELS.clear();
			GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
			GL11.glReadPixels(0, 0, W, H, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, PIXELS);
			byte[] f = new byte[W * H * 3];
			PIXELS.get(f);
			FRAMES.add(f);
		}
	}

	private static void write(String dir, String name) throws Exception {
		int rows = (FRAMES.size() + COLS - 1) / COLS;
		if (rows == 0) {
			return;
		}
		BufferedImage out = new BufferedImage(TILE_W * COLS, TILE_H * rows, BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = out.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		for (int i = 0; i < FRAMES.size(); i++) {
			byte[] f = FRAMES.get(i);
			BufferedImage one = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
			for (int y = 0; y < H; y++) {
				for (int x = 0; x < W; x++) {
					int o = ((H - 1 - y) * W + x) * 3;
					one.setRGB(x, y, (f[o] & 255) << 16 | (f[o + 1] & 255) << 8 | (f[o + 2] & 255));
				}
			}
			g.drawImage(one, i % COLS * TILE_W, i / COLS * TILE_H, TILE_W - 2, TILE_H - 2, null);
		}
		g.dispose();
		File file = new File(new File(dir, "screenshots"), name + ".png");
		file.getParentFile().mkdirs();
		javax.imageio.ImageIO.write(out, "png", file);
		written++;
		com.origin.client.OriginClient.LOGGER.info("[dev-shots] captured {} ({} moments)", name + ".png", FRAMES.size());
		FRAMES.clear();
	}

	/** Every packet from the server arrives this much later, in order; counts the swings sent to it. */
	@ChannelHandler.Sharable
	private static final class Lag extends ChannelDuplexHandler {
		@Override
		public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
			if (msg instanceof C0APacketAnimation) {
				swingPackets++;
			}
			super.write(ctx, msg, promise);
		}

		@Override
		public void channelRead(final ChannelHandlerContext ctx, final Object msg) {
			int ms = lagMs;
			if (ms <= 0) {
				ctx.fireChannelRead(msg);
			} else {
				ctx.executor().schedule(() -> {
					ctx.fireChannelRead(msg);
				}, ms, TimeUnit.MILLISECONDS);
			}
		}
	}
}
