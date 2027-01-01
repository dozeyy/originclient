package com.origin.client.client.hud;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.origin.client.OriginClient;
import com.origin.client.client.gui.ItemStacks;
import com.origin.client.client.gui.OriginShaders;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.mods.ModsConfigAccess;
import com.origin.client.client.render.ColorGrade;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix3x2f;

/**
 * Armor Status -> Hotbar Slots (Will, 2026-12-31): the four worn pieces in a 4-cell cut of the game's own
 * hotbar, standing beside it, each piece's durability above its cell in the colour of its durability bar.
 *
 * A HUD piece of its own ("armorslots", owned by the armorhud mod), so this look and the classic one each
 * keep their own saved spot: the one that is switched off measures 0x0, which hides it in the game, in
 * Edit HUD and in the Mod Menu preview.
 *
 * The strip is cut from the hud/hotbar sprite, so a resource pack that restyles the hotbar restyles it too.
 * All four cells show while any piece is worn (a missing piece leaves its cell empty), so pieces never shift.
 *
 * Its cells are see-through like the hotbar's, but in first person the hand or held item is behind them, which
 * made the strip lighter than the hotbar beside it. matchHotbar() puts what is behind the hotbar there instead.
 *
 * PER-VERSION DELTA (26.x): the HUD is only described here and drawn later, so nothing can be copied inside the
 * game's picture at this moment (this frame's world isn't drawn yet). Instead one GUI element is put under the whole
 * HUD (Behind): when the GUI renderer builds its vertices the world is finished and no HUD is on it yet, so it takes
 * a small copy of what is behind the hotbar then, and draws that behind the strip's cells. It draws with Color
 * Saturation's pipeline and amounts, because the hotbar stands on the graded world. GPU calls only through the game's
 * own encoder, so OpenGL and Vulkan take the same path.
 */
public final class ArmorSlotsHud {
	public static final String ID = "armorslots";
	private static final String MOD = "armorhud";

	private static final Identifier HOTBAR = Identifier.withDefaultNamespace("hud/hotbar");
	private static final int HOTBAR_W = 182, H = 22;   // the whole sprite
	private static final int CELL = 20;                // one slot's pitch; its item sits 3 px in and 3 px down
	private static final int W = 4 * CELL + 2;         // four cells + the 2 px the sprite ends with
	private static final int NUMBERS = 10;             // the row of numbers above the strip

	// The measured box is exactly what is drawn. Shared arrays: callers only read them.
	private static final int[] NOTHING = {0, 0}, SLOTS = {W, H}, SLOTS_AND_NUMBERS = {W, NUMBERS + H};

	private static final EquipmentSlot[] WORN = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
	private static final ItemStack[] STACKS = new ItemStack[4];   // refilled per call: nothing allocated per frame
	private static ItemStack[] sample;
	private static boolean sampleReal;                            // false = built before a world was loaded: pictures only

	// each cell's number, rebuilt only when its piece wears down or the option changes
	private static final String[] TEXT = new String[4];
	private static final long[] TEXT_OF = {-1, -1, -1, -1};

	// where the strip's cells were last drawn (GUI px), until matchHotbar() uses it
	private static boolean drawn;
	private static double drawnX, drawnY, drawnScale;
	// per 20 x 20 cell of the hotbar sprite: how far in from its edges every pixel has something drawn on it
	// (0 to 2), or -1 = the pack left a hole in the cell; worked out once per resource pack
	private static SpriteContents insetOf;
	private static final int[] INSET = new int[4];
	// Latched after a failure, until the hotbar's sprite changes (a pack reload): the cells then simply show
	// what is behind them.
	private static boolean matchBroken;
	/** Dev shots only: the "before" picture. */
	public static boolean matchOff;

	private ArmorSlotsHud() {
	}

	/** True when Armor Status uses this look (the classic piece then stays hidden). */
	public static boolean on() {
		return Mods.bool(MOD, "hotbarSlots");
	}

	/** Helmet to boots, or null when there is nothing to show (no armor worn; Edit HUD shows a sample set). */
	private static ItemStack[] pieces(Minecraft mc) {
		boolean any = false;
		if (mc.player != null) {
			for (int i = 0; i < 4; i++) {
				STACKS[i] = mc.player.getItemBySlot(WORN[i]);
				any |= !STACKS[i].isEmpty();
			}
		}
		if (any) {
			return STACKS;
		}
		if (!HudElements.editorPreview) {
			return null;
		}
		if (sample == null || !sampleReal && ItemStacks.ready()) {
			sampleReal = ItemStacks.ready();
			sample = new ItemStack[]{ItemStacks.of(Items.DIAMOND_HELMET), ItemStacks.of(Items.DIAMOND_CHESTPLATE),
					ItemStacks.of(Items.DIAMOND_LEGGINGS), ItemStacks.of(Items.DIAMOND_BOOTS)};
		}
		return sample;
	}

	public static int[] size(Minecraft mc) {
		if (!on() || pieces(mc) == null) {
			return NOTHING;
		}
		return Mods.mode(MOD, "durabilityPos").equals("Hidden") ? SLOTS : SLOTS_AND_NUMBERS;
	}

	/**
	 * Where a piece starts while this look is in use, or null for its usual default: the strip itself (right
	 * of whatever vanilla draws beside the hotbar right now), and the pieces that step out of its way while it
	 * covers their usual spot. A spot the player chose always wins (HudPos.load reads it first).
	 */
	static double[] defaultSpot(String id) {
		Minecraft mc = Minecraft.getInstance();
		if (id.equals(ID)) {
			if (mc.player == null) {
				return null;
			}
			boolean leftHanded = mc.player.getMainArm() == HumanoidArm.LEFT;
			return HudLayout.armorSlots(leftHanded && !mc.player.getOffhandItem().isEmpty(),
					!leftHanded && mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR);
		}
		if (!HudLayout.makesRoomForArmorSlots(id) || !Mods.on(MOD) || mc.player == null) {
			return null;
		}
		int[] size = size(mc);
		if (size[0] == 0) {
			return null;   // the strip is off, or there is nothing to show in it
		}
		double[] at = ModsConfigAccess.hud(ID);
		if (at == null || at.length < 4) {
			at = defaultSpot(ID);
		}
		int sw = mc.getWindow().getGuiScaledWidth(), sh = mc.getWindow().getGuiScaledHeight();
		double w = size[0] * at[3], h = size[1] * at[3];
		return HudLayout.besideArmorSlots(id, HudLayout.left(ID, (int) at[0], at[1], sw, w),
				HudLayout.top((int) at[0], at[2], sh, h), w, h, sw, sh);
	}

	/** Told where the strip is on screen each time it is drawn, in the game and in Edit HUD. */
	static void drawnAt(double x, double y, double scale, int h) {
		if (h > 0) {
			drawn = true;
			drawnX = x;
			drawnY = y + (h - H) * scale;   // below the numbers
			drawnScale = scale;
		}
	}

	/**
	 * Before anything of the HUD: puts the picture behind the hotbar's four middle cells behind the strip's cells,
	 * so both are the same see-through grey over the same thing, in any light and with any shader pack. The middle
	 * cells, because the main hand, the offhand and a shield all stay clear of them. Uses where the strip was drawn
	 * in the frame before, which is only ever set while it really shows. First person only (nothing is in front of
	 * the world otherwise), not in spectator (no hotbar), and only on the hotbar's level: elsewhere there is no
	 * hotbar beside it to match.
	 */
	public static void matchHotbar(GuiGraphicsExtractor g, Minecraft mc) {
		if (!drawn) {
			return;
		}
		drawn = false;
		if (matchOff || !mc.options.getCameraType().isFirstPerson() || mc.player == null || mc.player.isSpectator()) {
			return;
		}
		try {
			int sw = mc.getWindow().getGuiScaledWidth(), sh = mc.getWindow().getGuiScaledHeight();
			int bar = sw / 2 - HOTBAR_W / 2;
			boolean beside = drawnX >= bar + HOTBAR_W || drawnX + W * drawnScale <= bar;
			if (!beside || drawnY + H * drawnScale <= sh - H) {
				return;
			}
			readSprite(mc);
			if (matchBroken || OriginShaders.grade() == null) {
				return;   // (the pipeline says why in the log itself)
			}
			if (BEHIND.aim(mc, bar + 1 + 2 * CELL, sh - H + 1)) {
				g.guiRenderState.addGuiElement(BEHIND);
			}
		} catch (Throwable t) {
			matchFailed(t);
		}
	}

	private static void matchFailed(Throwable t) {
		if (!matchBroken) {
			matchBroken = true;
			OriginClient.LOGGER.warn("Origin: the armor slots can't match the hotbar's colour; they show what is behind them", t);
		}
	}

	private static final Behind BEHIND = new Behind();

	/** The picture behind the strip's cells. One instance, aimed again each frame: nothing is allocated. */
	private static final class Behind implements GuiElementRenderState {
		private static final Matrix3x2f POSE = new Matrix3x2f();   // plain GUI px
		// The picture's corner up to and with the hotbar's 4 cells, in real pixels. Not just the cells: on OpenGL the
		// game's copyTextureToTexture hands (x, y, width, height) to a blit that wants two corners, so a copy is only
		// right when every offset is 0 (bytecode of 26.1.2, 26.2 and 26.3; Vulkan's copy is right either way).
		private TextureTarget copy;
		private TextureSetup texture;
		private RenderTarget main;       // what to copy from when the vertices are built; null = taken
		private int srcX, srcY, cellPx, color;
		private boolean taken;
		private double x, y, scale;
		private ScreenRectangle bounds;

		/** Notes where to copy from (the cells' top left corner, GUI px) and to; false if that isn't on screen. */
		boolean aim(Minecraft mc, int fromX, int fromY) {
			int gs = mc.getWindow().getGuiScale(), w = 4 * CELL * gs, h = CELL * gs;
			main = mc.gameRenderer.mainRenderTarget();
			if (main == null || main.getColorTexture() == null) {
				return false;
			}
			srcX = fromX * gs;
			srcY = main.height - fromY * gs - h;   // the picture's rows run bottom up
			if (srcX < 0 || srcY < 0 || srcX + w > main.width || srcY + h > main.height) {
				return false;   // a window too small for its own hotbar
			}
			cellPx = CELL * gs;
			int cw = srcX + w, ch = srcY + h;
			if (copy == null || copy.width != cw || copy.height != ch) {
				if (copy != null) {
					copy.destroyBuffers();
				}
				copy = new TextureTarget("origin_armor_slots", cw, ch, GpuFormat.RGBA8_UNORM, null);
				GpuTextureView view = copy.getColorTextureView();
				texture = TextureSetup.singleTexture(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			}
			taken = false;
			color = ColorGrade.amounts();
			if (bounds == null || x != drawnX || y != drawnY || scale != drawnScale) {
				x = drawnX;
				y = drawnY;
				scale = drawnScale;
				int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
				bounds = new ScreenRectangle(x0, y0, (int) Math.ceil(x + W * scale) - x0, (int) Math.ceil(y + H * scale) - y0);
			}
			return true;
		}

		/** The world is drawn and no HUD is on it yet: the one moment to take the copy. */
		@Override
		public void buildVertices(VertexConsumer vc) {
			if (main != null) {
				try {
					RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getColorTexture(),
							copy.getColorTexture(), 0, 0, 0, 0, 0, copy.width, copy.height);
					taken = true;
				} catch (Throwable t) {
					matchFailed(t);
				}
				main = null;
			}
			for (int i = 0; i < 4; i++) {
				// a pack left (part of) this cell empty: a square would show by itself, so it gets no size
				boolean show = taken && INSET[i] >= 0;
				int in = show ? INSET[i] : 0, size = show ? CELL - 2 * in : 0;
				float x0 = (float) (x + (1 + i * CELL + in) * scale), x1 = (float) (x0 + size * scale);
				float y0 = (float) (y + (1 + in) * scale), y1 = (float) (y0 + size * scale);
				float px = cellPx / (float) CELL, cw = Math.max(1, copy.width), ch = Math.max(1, copy.height);
				float u0 = (srcX + (i * CELL + in) * px) / cw, u1 = u0 + size * px / cw;
				float v0 = (srcY + cellPx - in * px) / ch, v1 = v0 - size * px / ch;   // bottom up, like the picture
				vc.addVertexWith2DPose(POSE, x0, y0).setColor(color).setUv(u0, v0);
				vc.addVertexWith2DPose(POSE, x0, y1).setColor(color).setUv(u0, v1);
				vc.addVertexWith2DPose(POSE, x1, y1).setColor(color).setUv(u1, v1);
				vc.addVertexWith2DPose(POSE, x1, y0).setColor(color).setUv(u1, v0);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return OriginShaders.grade();
		}

		@Override
		public TextureSetup textureSetup() {
			return texture;
		}

		@Override
		public ScreenRectangle scissorArea() {
			return null;
		}

		@Override
		public ScreenRectangle bounds() {
			return bounds;
		}
	}

	/** Finds how much of each cell has no fully see-through pixel, when the hotbar's sprite changed. */
	private static void readSprite(Minecraft mc) {
		SpriteContents c = mc.getAtlasManager().getAtlasOrThrow(AtlasIds.GUI).getSprite(HOTBAR).contents();
		if (c == insetOf) {
			return;
		}
		insetOf = c;   // first: a sprite that can't be read fails once, not every frame
		matchBroken = false;
		int k = Math.max(1, c.width() / HOTBAR_W);   // a pack's sprite may be 2x, 4x, ... the size
		for (int i = 0; i < 4; i++) {
			INSET[i] = -1;
			for (int inset = 2; inset >= 0 && solid(c, k, 1 + inset + i * CELL, 1 + inset, CELL - 2 * inset); inset--) {
				INSET[i] = inset;
			}
		}
	}

	private static boolean solid(SpriteContents c, int k, int x0, int y0, int size) {
		if (c.width() < HOTBAR_W || c.height() < H * k) {
			return false;   // too small, or wide but not as tall: reading on would leave the image
		}
		for (int y = y0 * k; y < (y0 + size) * k; y++) {
			for (int x = x0 * k; x < (x0 + size) * k; x++) {
				if (c.isTransparent(0, x, y)) {
					return false;
				}
			}
		}
		return true;
	}

	public static void render(GuiGraphicsExtractor g, Minecraft mc, int w, int h) {
		ItemStack[] pieces = on() ? pieces(mc) : null;
		if (pieces == null) {
			return;
		}
		int top = h - H;   // 0 when the numbers are hidden
		g.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, HOTBAR_W, H, 0, 0, 0, top, 4 * CELL, H);
		g.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, HOTBAR_W, H, HOTBAR_W - 2, 0, 4 * CELL, top, 2, H);
		for (int i = 0; i < 4; i++) {
			if (!pieces[i].isEmpty()) {
				g.item(pieces[i], 3 + i * CELL, top + 3);
				g.itemDecorations(mc.font, pieces[i], 3 + i * CELL, top + 3);   // the durability bar
			}
		}
		if (top > 0) {
			numbers(g, mc, pieces);
		}
	}

	private static void numbers(GuiGraphicsExtractor g, Minecraft mc, ItemStack[] pieces) {
		boolean percent = Mods.mode(MOD, "damageDisplay").equals("Percent");
		boolean shadow = Mods.bool(MOD, "textShadow");
		int widest = 1;
		for (int i = 0; i < 4; i++) {
			if (pieces[i].isDamageableItem()) {
				widest = Math.max(widest, mc.font.width(text(i, pieces[i], percent)));
			}
		}
		// "100%" and 4-digit numbers are wider than a cell: the whole row shrinks so neighbours never touch
		float s = Math.min(1f, CELL / (float) widest);
		var p = g.pose();
		for (int i = 0; i < 4; i++) {
			if (!pieces[i].isDamageableItem()) {
				continue;
			}
			String t = text(i, pieces[i], percent);
			p.pushMatrix();
			p.translate(11 + i * CELL - mc.font.width(t) * s / 2f, NUMBERS - 9 * s);
			p.scale(s, s);
			g.text(mc.font, t, 0, 0, 0xFF000000 | pieces[i].getBarColor(), shadow);
			p.popMatrix();
		}
	}

	private static String text(int i, ItemStack stack, boolean percent) {
		int max = stack.getMaxDamage(), left = max - stack.getDamageValue();
		int shown = percent ? (int) Math.round(left * 100.0 / max) : left;
		long of = (long) shown << 1 | (percent ? 1 : 0);
		if (TEXT_OF[i] != of) {
			TEXT_OF[i] = of;
			TEXT[i] = percent ? shown + "%" : String.valueOf(shown);
		}
		return TEXT[i];
	}
}
