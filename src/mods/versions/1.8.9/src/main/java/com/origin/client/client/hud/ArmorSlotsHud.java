package com.origin.client.client.hud;

import com.origin.client.OriginClient;
import com.origin.client.client.gui.Gfx;
import com.origin.client.client.gui.Pose;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.mods.ModsConfigAccess;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.ARBFramebufferObject;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.EXTFramebufferBlit;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

/**
 * Armor Status -> Hotbar Slots (Will, 2026-12-31): the four worn pieces in a 4-cell cut of the game's own
 * hotbar, standing beside it, each piece's durability above its cell in the colour of its durability bar.
 *
 * A HUD piece of its own ("armorslots", owned by the armorhud mod), so this look and the classic one each
 * keep their own saved spot: the one that is switched off measures 0x0, which hides it in the game, in
 * Edit HUD and in the Mod Menu preview.
 *
 * The strip is cut from the hotbar in gui/widgets.png, so a resource pack that restyles the hotbar restyles it too.
 * All four cells show while any piece is worn (a missing piece leaves its cell empty), so pieces never shift.
 *
 * Its cells are see-through like the hotbar's, but in first person the hand or held item is behind them, which
 * made the strip lighter than the hotbar beside it. matchHotbar() puts what is behind the hotbar there instead.
 *
 * 1.8.9 against 1.21.1's: no offhand and no attack indicator, so the default spot never shifts; the hotbar is a
 * corner of a 256 px sheet, not a sprite; the picture is only there to copy with framebuffers on.
 */
public final class ArmorSlotsHud {
	public static final String ID = "armorslots";
	private static final String MOD = "armorhud";

	private static final ResourceLocation WIDGETS = new ResourceLocation("textures/gui/widgets.png");
	private static final int SHEET = 256;
	private static final int HOTBAR_W = 182, H = 22;   // the hotbar, in the sheet's top left corner
	private static final int CELL = 20;                // one slot's pitch; its item sits 3 px in and 3 px down
	private static final int W = 4 * CELL + 2;         // four cells + the 2 px the hotbar ends with
	private static final int NUMBERS = 10;             // the row of numbers above the strip

	// The measured box is exactly what is drawn. Shared arrays: callers only read them.
	static final int[] NOTHING = {0, 0};
	private static final int[] SLOTS = {W, H}, SLOTS_AND_NUMBERS = {W, NUMBERS + H};

	private static final ItemStack[] STACKS = new ItemStack[4];   // refilled per call: nothing allocated per frame
	private static ItemStack[] sample;

	// each cell's number, rebuilt only when its piece wears down or the option changes
	private static final String[] TEXT = new String[4];
	private static final long[] TEXT_OF = {-1, -1, -1, -1};

	// where the strip's cells were last drawn (GUI px), until matchHotbar() uses it
	private static boolean drawn;
	private static double drawnX, drawnY, drawnScale;
	// per 20 x 20 cell of the hotbar: how far in from its edges every pixel has something drawn on it
	// (0 to 2), or -1 = the pack left a hole in the cell; worked out once per resource pack
	private static boolean sheetRead, listening;
	private static final int[] INSET = new int[4];
	// Latched after a failure, until the resource packs reload: the cells then simply show what is behind them.
	private static boolean matchBroken;
	/** Dev shots only: the "before" picture. */
	public static boolean matchOff;

	private ArmorSlotsHud() {
	}

	/** True when Armor Status uses this look (the classic piece then stays hidden). */
	public static boolean on() {
		return Mods.bool(MOD, "hotbarSlots");
	}

	/** Helmet to boots (null = none worn there), or null when there is nothing to show (no armor; Edit HUD shows a sample set). */
	private static ItemStack[] pieces(Minecraft mc) {
		boolean any = false;
		if (mc.thePlayer != null) {
			for (int i = 0; i < 4; i++) {
				STACKS[i] = mc.thePlayer.inventory.armorInventory[3 - i];   // 1.8.9 counts from the boots
				any |= STACKS[i] != null;
			}
		}
		if (any) {
			return STACKS;
		}
		if (!HudElements.editorPreview) {
			return null;
		}
		if (sample == null) {
			sample = new ItemStack[]{new ItemStack(Items.diamond_helmet), new ItemStack(Items.diamond_chestplate),
					new ItemStack(Items.diamond_leggings), new ItemStack(Items.diamond_boots)};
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
	 * Where a piece starts while this look is in use, or null for its usual default: the strip itself (beside the
	 * hotbar), and the pieces that step out of its way while it covers their usual spot. A spot the player chose
	 * always wins (HudPos.load reads it first).
	 */
	static double[] defaultSpot(String id) {
		if (id.equals(ID)) {
			return HudLayout.armorSlots(false, false);   // nothing else stands beside 1.8.9's hotbar
		}
		Minecraft mc = Minecraft.getMinecraft();
		if (!HudLayout.makesRoomForArmorSlots(id) || !Mods.on(MOD) || mc.thePlayer == null) {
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
		ScaledResolution res = Gfx.scaled();
		int sw = res.getScaledWidth(), sh = res.getScaledHeight();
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
	 * shader pack (the world and its effects are finished by now). The middle cells, because the hand stays
	 * clear of them. Uses where the strip was drawn in the frame before, which is only ever set while it really
	 * shows. First person only (nothing is in front of the world otherwise), not in spectator (no hotbar), and
	 * only on the hotbar's level: elsewhere there is no hotbar beside it to match.
	 * With framebuffers off (the video option, OptiFine's Fast Render or antialiasing) the window itself is the
	 * picture and can't be copied from like this: the cells then show what is behind them.
	 */
	public static void matchHotbar(Minecraft mc) {
		if (!drawn) {
			return;
		}
		drawn = false;
		if (matchOff || mc.gameSettings.thirdPersonView != 0 || mc.thePlayer == null || mc.thePlayer.isSpectator()
				|| !OpenGlHelper.isFramebufferEnabled()) {
			return;
		}
		try {
			ScaledResolution res = Gfx.scaled();
			int sw = res.getScaledWidth(), sh = res.getScaledHeight();
			int bar = sw / 2 - HOTBAR_W / 2;
			boolean beside = drawnX >= bar + HOTBAR_W || drawnX + W * drawnScale <= bar;
			if (!beside || drawnY + H * drawnScale <= sh - H) {
				return;
			}
			readSheet(mc);
			if (matchBroken) {
				return;
			}
			// No GL state is touched: the copy reads from and writes to the framebuffer the game has bound for its
			// HUD already, and only a scissor could clip it (off here in vanilla).
			int gs = Gfx.guiScale(), winH = mc.getFramebuffer().framebufferHeight;
			for (int i = 0; i < 4; i++) {
				int in = 1 + INSET[i], size = CELL - 2 * INSET[i];
				if (in == 0) {
					continue;   // a pack left (part of) this cell empty: a copied square would show by itself
				}
				double from = bar + in + (i + 2) * CELL, to = drawnX + (in + i * CELL) * drawnScale;
				copy(winH, gs, from, sh - H + in, from + size, sh - H + in + size,
						to, drawnY + in * drawnScale, to + size * drawnScale, drawnY + (in + size) * drawnScale);
			}
		} catch (Throwable t) {
			if (matchBroken) {
				return;
			}
			matchBroken = true;
			OriginClient.LOGGER.warn("Origin: the armor slots can't match the hotbar's colour; they show what is behind them", t);
		}
	}

	/** Copies one box of the picture onto another (corners in GUI px from the top left; the picture's rows run bottom up). */
	private static void copy(int winH, int gs, double x0, double y0, double x1, double y1,
			double toX0, double toY0, double toX1, double toY1) {
		int sx0 = px(x0, gs), sy0 = winH - px(y1, gs), sx1 = px(x1, gs), sy1 = winH - px(y0, gs);
		int dx0 = px(toX0, gs), dy0 = winH - px(toY1, gs), dx1 = px(toX1, gs), dy1 = winH - px(toY0, gs);
		// the same three ways OpenGlHelper knows to make a framebuffer
		ContextCapabilities caps = GLContext.getCapabilities();
		if (caps.OpenGL30) {
			GL30.glBlitFramebuffer(sx0, sy0, sx1, sy1, dx0, dy0, dx1, dy1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
		} else if (caps.GL_ARB_framebuffer_object) {
			ARBFramebufferObject.glBlitFramebuffer(sx0, sy0, sx1, sy1, dx0, dy0, dx1, dy1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
		} else if (caps.GL_EXT_framebuffer_blit) {
			EXTFramebufferBlit.glBlitFramebufferEXT(sx0, sy0, sx1, sy1, dx0, dy0, dx1, dy1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
		} else {
			throw new UnsupportedOperationException("this graphics driver can't copy between framebuffers");
		}
	}

	private static int px(double gui, int gs) {
		return (int) Math.round(gui * gs);
	}

	/** Finds how much of each cell has no fully see-through pixel, once and again after the resource packs change. */
	private static void readSheet(Minecraft mc) throws java.io.IOException {
		if (sheetRead) {
			return;
		}
		sheetRead = true;   // first: a sheet that can't be read fails once, not every frame
		matchBroken = false;
		if (!listening) {
			listening = true;
			// registering also runs the listener once, right away: hence sheetRead again below
			((IReloadableResourceManager) mc.getResourceManager()).registerReloadListener(new IResourceManagerReloadListener() {
				@Override
				public void onResourceManagerReload(IResourceManager resources) {
					sheetRead = false;
				}
			});
			sheetRead = true;
		}
		BufferedImage img;
		try (InputStream in = mc.getResourceManager().getResource(WIDGETS).getInputStream()) {
			img = ImageIO.read(in);
		}
		for (int i = 0; i < 4; i++) {
			INSET[i] = -1;
			for (int inset = 2; inset >= 0 && solid(img, 1 + inset + i * CELL, 1 + inset, CELL - 2 * inset); inset--) {
				INSET[i] = inset;
			}
		}
	}

	private static boolean solid(BufferedImage img, int x0, int y0, int size) {
		int k = img.getWidth() / SHEET;   // a pack's sheet may be 2x, 4x, ... the size
		if (k < 1 || img.getHeight() < H * k) {
			return false;   // too small, or wide but not as tall: reading on would leave the image
		}
		for (int y = y0 * k; y < (y0 + size) * k; y++) {
			for (int x = x0 * k; x < (x0 + size) * k; x++) {
				if (img.getRGB(x, y) >>> 24 == 0) {
					return false;
				}
			}
		}
		return true;
	}

	public static void render(Gfx g, Minecraft mc, int w, int h) {
		ItemStack[] pieces = on() ? pieces(mc) : null;
		if (pieces == null) {
			return;
		}
		int top = h - H;   // 0 when the numbers are hidden
		Gfx.defaultBlend();   // the cells are see-through, like the hotbar's
		Gfx.resetColor();
		g.blit(WIDGETS, 0, top, 0, 0, 4 * CELL, H);
		g.blit(WIDGETS, 4 * CELL, top, HOTBAR_W - 2, 0, 2, H);
		GlStateManager.disableBlend();
		for (int i = 0; i < 4; i++) {
			if (pieces[i] != null) {
				g.renderItem(pieces[i], 3 + i * CELL, top + 3);
				g.renderItemDecorations(mc.fontRendererObj, pieces[i], 3 + i * CELL, top + 3);   // the durability bar
			}
		}
		if (top > 0) {
			numbers(g, mc, pieces);
		}
	}

	private static void numbers(Gfx g, Minecraft mc, ItemStack[] pieces) {
		boolean percent = Mods.mode(MOD, "damageDisplay").equals("Percent");
		boolean shadow = Mods.bool(MOD, "textShadow");
		int widest = 1;
		for (int i = 0; i < 4; i++) {
			if (wears(pieces[i])) {
				widest = Math.max(widest, mc.fontRendererObj.getStringWidth(text(i, pieces[i], percent)));
			}
		}
		// "100%" and 4-digit numbers are wider than a cell: the whole row shrinks so neighbours never touch
		float s = Math.min(1f, CELL / (float) widest);
		Pose p = g.pose();
		for (int i = 0; i < 4; i++) {
			if (!wears(pieces[i])) {
				continue;
			}
			String t = text(i, pieces[i], percent);
			p.pushPose();
			try {
				p.translate(11 + i * CELL - mc.fontRendererObj.getStringWidth(t) * s / 2f, NUMBERS - 9 * s, 0);
				p.scale(s, s, 1f);
				g.drawString(mc.fontRendererObj, t, 0, 0, barColor(pieces[i]), shadow);
			} finally {
				p.popPose();
			}
		}
	}

	private static boolean wears(ItemStack stack) {
		return stack != null && stack.isItemStackDamageable();
	}

	/** The durability bar's own colour: RenderItem.renderItemOverlayIntoGUI goes from green to red like this. */
	private static int barColor(ItemStack stack) {
		int green = (int) Math.round(255.0 - stack.getItem().getDurabilityForDisplay(stack) * 255.0);
		green = Math.max(0, Math.min(255, green));   // a modded item may answer outside 0 to 1
		return 0xFF000000 | 255 - green << 16 | green << 8;
	}

	private static String text(int i, ItemStack stack, boolean percent) {
		int max = stack.getMaxDamage(), left = max - stack.getItemDamage();
		int shown = percent ? (int) Math.round(left * 100.0 / max) : left;
		long of = (long) shown << 1 | (percent ? 1 : 0);
		if (TEXT_OF[i] != of) {
			TEXT_OF[i] = of;
			TEXT[i] = percent ? shown + "%" : String.valueOf(shown);
		}
		return TEXT[i];
	}
}
