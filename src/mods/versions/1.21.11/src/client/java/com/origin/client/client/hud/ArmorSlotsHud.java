package com.origin.client.client.hud;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.origin.client.OriginClient;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.mods.ModsConfigAccess;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.OptionalInt;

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
 * PER-VERSION DELTA (1.21.11): the picture is a GPU texture that is copied through the command encoder, which can't
 * scale and throws for a box outside the texture. So the copy goes through textures of its own (behind -> fitted)
 * and is clamped; and it runs before Color Saturation's snapshot instead of after the grade (GuiHudMixin).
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
	// the picture behind the hotbar's four cells, and the same at the strip's size when that is not the hotbar's
	private static TextureTarget behind, fitted;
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
		if (sample == null) {
			sample = new ItemStack[]{new ItemStack(Items.DIAMOND_HELMET), new ItemStack(Items.DIAMOND_CHESTPLATE),
					new ItemStack(Items.DIAMOND_LEGGINGS), new ItemStack(Items.DIAMOND_BOOTS)};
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
	 * Before the game draws its HUD: copies the picture behind the hotbar's four middle cells to behind the
	 * strip's cells, so both are the same see-through grey over the same thing, in any light and with any
	 * shader pack (the world and its effects are finished by now). The middle cells, because the main hand, the
	 * offhand and a shield all stay clear of them. Uses where the strip was drawn in the frame before, which is
	 * only ever set while it really shows. First person only (nothing is in front of the world otherwise), not
	 * in spectator (no hotbar), and only on the hotbar's level: elsewhere there is no hotbar beside it to match.
	 */
	public static void matchHotbar(Minecraft mc) {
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
			if (matchBroken) {
				return;
			}
			double gs = mc.getWindow().getGuiScale();
			copyCells(mc.getMainRenderTarget(), gs, bar + 1 + 2 * CELL, sh - H + 1, drawnX + drawnScale, drawnY + drawnScale);
		} catch (Throwable t) {
			if (matchBroken) {
				return;
			}
			matchBroken = true;
			OriginClient.LOGGER.warn("Origin: the armor slots can't match the hotbar's colour; they show what is behind them", t);
		}
	}

	/**
	 * Copies the four cells of the hotbar at x, y to the strip's cells at toX, toY (GUI px from the top left; the
	 * texture's rows run bottom up).
	 */
	private static void copyCells(RenderTarget main, double gs, double x, double y, double toX, double toY) {
		int x0 = px(x, gs), y0 = px(y, gs), w = px(x + 4 * CELL, gs) - x0, h = px(y + CELL, gs) - y0;
		int toX0 = px(toX, gs), toY0 = px(toY, gs);
		int toW = px(toX + 4 * CELL * drawnScale, gs) - toX0, toH = px(toY + CELL * drawnScale, gs) - toY0;
		if (w <= 0 || h <= 0 || toW <= 0 || toH <= 0 || x0 < 0 || y0 < 0 || x0 + w > main.width || y0 + h > main.height) {
			return;   // a window too small for the hotbar
		}
		var encoder = RenderSystem.getDevice().createCommandEncoder();
		behind = target(behind, "origin_hotbar_behind", w, h);
		encoder.copyTextureToTexture(main.getColorTexture(), behind.getColorTexture(), 0, 0, 0, x0, main.height - y0 - h, w, h);
		TextureTarget from = behind;
		if (toW != w || toH != h) {
			from = fitted = target(fitted, "origin_hotbar_fitted", toW, toH);
			try (var pass = encoder.createRenderPass(() -> "Origin armor slots", fitted.getColorTextureView(), OptionalInt.empty())) {
				pass.setPipeline(RenderPipelines.TRACY_BLIT);   // vanilla's plain full-target copy: no blending, no depth
				RenderSystem.bindDefaultUniforms(pass);
				pass.bindTexture("InSampler", behind.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
				pass.draw(0, 3);
			}
		}
		for (int i = 0; i < 4; i++) {
			if (INSET[i] < 0) {
				continue;   // a pack left (part of) this cell empty: a copied square would show by itself
			}
			double in = INSET[i] * drawnScale;
			// the cell's box on screen, cut to the part that is inside the picture
			int cx0 = Math.max(0, px(toX + i * CELL * drawnScale + in, gs));
			int cx1 = Math.min(main.width, px(toX + (i + 1) * CELL * drawnScale - in, gs));
			int cy0 = Math.max(0, px(toY + in, gs)), cy1 = Math.min(main.height, px(toY + CELL * drawnScale - in, gs));
			if (cx1 > cx0 && cy1 > cy0) {
				encoder.copyTextureToTexture(from.getColorTexture(), main.getColorTexture(), 0, cx0, main.height - cy1,
						cx0 - toX0, toY0 + toH - cy1, cx1 - cx0, cy1 - cy0);
			}
		}
	}

	/** The texture itself, or a new one when the size it needs changed. */
	private static TextureTarget target(TextureTarget t, String name, int w, int h) {
		if (t != null && t.width == w && t.height == h) {
			return t;
		}
		if (t != null) {
			t.destroyBuffers();
		}
		return new TextureTarget(name, w, h, false);
	}

	private static int px(double gui, double gs) {
		return (int) Math.round(gui * gs);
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

	public static void render(GuiGraphics g, Minecraft mc, int w, int h) {
		ItemStack[] pieces = on() ? pieces(mc) : null;
		if (pieces == null) {
			return;
		}
		int top = h - H;   // 0 when the numbers are hidden
		g.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, HOTBAR_W, H, 0, 0, 0, top, 4 * CELL, H);
		g.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, HOTBAR_W, H, HOTBAR_W - 2, 0, 4 * CELL, top, 2, H);
		for (int i = 0; i < 4; i++) {
			if (!pieces[i].isEmpty()) {
				g.renderItem(pieces[i], 3 + i * CELL, top + 3);
				g.renderItemDecorations(mc.font, pieces[i], 3 + i * CELL, top + 3);   // the durability bar
			}
		}
		if (top > 0) {
			numbers(g, mc, pieces);
		}
	}

	private static void numbers(GuiGraphics g, Minecraft mc, ItemStack[] pieces) {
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
			g.drawString(mc.font, t, 0, 0, 0xFF000000 | pieces[i].getBarColor(), shadow);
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
