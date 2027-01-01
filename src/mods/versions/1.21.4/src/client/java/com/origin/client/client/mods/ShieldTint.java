package com.origin.client.client.mods;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.origin.client.OriginClient;
import com.origin.client.client.gui.OriginColorPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ShieldModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.resources.model.Material;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Broken Shield Tint: a shield an axe knocked out is red until it works again, in the hands of whoever holds it.
 *
 * When: your own shield for exactly as long as vanilla keeps it on cooldown. Other players' cooldowns are not
 * sent, but Player.disableShield also broadcasts entity event 30, so theirs runs 100 ticks from that event
 * (disableShield's own length) or until they are seen raising a shield again.
 *
 * Where (PER-VERSION 1.21.4): ItemModelResolver.updateForTopItem is the last place that knows the holder, for first
 * and third person alike, so ShieldTintResolveMixin puts the colour on the item's render state there;
 * ShieldTintStateMixin hands it over while that state draws, and ShieldTintDrawMixin draws it on top. Inventory
 * slots pass their player too, so only the four in-hand contexts count.
 * 1.21.2 and 1.21.3 draw items another way (none of these classes exist there): the mod isn't offered on them.
 *
 * How: one more layer in the buffer vanilla's banner patterns on shields use (Sheets.shieldSheet: blended, drawn
 * after the base, same vertices), from a plain white sprite this mod adds to the shield atlas
 * (assets/minecraft/atlases/shield_patterns.json). So it blends, can't z-fight, and Sodium and Iris treat it like
 * any shield pattern.
 */
public final class ShieldTint {
	public static final String MOD = "shieldtint";
	private static final byte SHIELD_DISABLED = 30;   // entity event
	private static final int DISABLED_TICKS = 100;
	/** The event arrives just before the "raised" flag clears, so a raised shield only counts after this. */
	private static final int SETTLE_TICKS = 10;

	private static final Material WHITE = new Material(Sheets.SHIELD_SHEET,
			ResourceLocation.fromNamespaceAndPath("originclient", "entity/shield_tint"));

	/** Set by the first exception in any hook: shields then stay vanilla until restart. */
	private static boolean broken = false;
	/** ARGB for the item being drawn right now, 0 = no tint. Render thread only. */
	private static int tint = 0;

	private ShieldTint() {
	}

	/** On Player (ShieldTintPlayerMixin): the tickCount its shield was knocked out at + 1, 0 = it works.
	 *  Kept on the entity, so it goes away with the player or the world. */
	public interface Holder {
		int originclient$shieldBrokenAt();

		void originclient$shieldBrokenAt(int tickPlusOne);
	}

	/** Hooks call this from their catch: log once, then the mod stays off. */
	public static void fail(String where, Throwable t) {
		tint = 0;
		if (!broken) {
			broken = true;
			OriginClient.LOGGER.warn("Origin Broken Shield Tint: {} failed, shields stay normal", where, t);
		}
	}

	public static void onEntityEvent(Player p, byte event) {
		if (event == SHIELD_DISABLED && p instanceof Holder h) {
			h.originclient$shieldBrokenAt(p.tickCount + 1);
		}
	}

	/** An item is being prepared for drawing: its tint, 0 = none. */
	public static int tintFor(LivingEntity holder, ItemStack stack, ItemDisplayContext ctx) {
		boolean inHand = ctx == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND || ctx == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
				|| ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
		if (broken || !inHand || !stack.is(Items.SHIELD) || !(holder instanceof Player p) || !Mods.on(MOD) || !knockedOut(p, stack)) {
			return 0;
		}
		return OriginColorPicker.liveColor(MOD, "color");
	}

	/** An item with this tint is about to be drawn. */
	public static void begin(int argb) {
		tint = argb;
	}

	public static void end() {
		tint = 0;
	}

	private static boolean knockedOut(Player p, ItemStack shield) {
		if (p == Minecraft.getInstance().player) {
			return p.getCooldowns().isOnCooldown(shield);
		}
		if (!(p instanceof Holder h) || h.originclient$shieldBrokenAt() == 0) {
			return false;
		}
		int age = p.tickCount + 1 - h.originclient$shieldBrokenAt();
		boolean raised = age > SETTLE_TICKS && p.isUsingItem() && p.getUseItem().is(Items.SHIELD);
		if (age < 0 || age >= DISABLED_TICKS || raised) {
			h.originclient$shieldBrokenAt(0);
			return false;
		}
		return true;
	}

	/** The shield model was just drawn: the colour goes over it, at the same place. */
	public static void draw(ShieldModel model, PoseStack ps, MultiBufferSource buffers, int light, int overlay) {
		if (tint >>> 24 == 0) {
			return;
		}
		ps.pushPose();
		try {
			ps.scale(1F, -1F, -1F);   // vanilla's own flip for the shield model
			VertexConsumer vc = WHITE.sprite().wrap(buffers.getBuffer(Sheets.shieldSheet()));
			model.handle().render(ps, vc, light, overlay, tint);
			model.plate().render(ps, vc, light, overlay, tint);
		} finally {
			ps.popPose();
		}
	}
}
