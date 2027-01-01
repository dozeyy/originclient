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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Broken Shield Tint: a shield an axe knocked out is red until it works again, in the hands of whoever holds it.
 *
 * When: your own shield for exactly as long as vanilla keeps it on cooldown. Other players' cooldowns are not
 * sent, but Player.disableShield also broadcasts entity event 30, so theirs runs 100 ticks from that event
 * (disableShield's own length) or until they are seen raising a shield again.
 *
 * Where: ShieldTintHeldMixin marks the held shield being drawn (ItemInHandRenderer.renderItem is the one method
 * that carries the entity, for first and third person alike); ShieldTintDrawMixin then draws the colour on top.
 * Shields in inventories, item frames and on the ground never pass through that method.
 *
 * How: one more layer in the buffer vanilla's banner patterns on shields use (Sheets.shieldSheet: blended, drawn
 * after the base, same vertices), from a plain white sprite this mod adds to the shield atlas
 * (register(): atlas files only exist from 1.19.3). So it blends, can't z-fight, and Sodium and Iris treat it like
 * any shield pattern.
 */
public final class ShieldTint {
	public static final String MOD = "shieldtint";
	private static final byte SHIELD_DISABLED = 30;   // entity event
	private static final int DISABLED_TICKS = 100;
	/** The event arrives just before the "raised" flag clears, so a raised shield only counts after this. */
	private static final int SETTLE_TICKS = 10;

	// Sheets.SHIELD_SHEET written out: register() runs at start-up, too early to load Sheets (it lists the sign
	// woods then and there, and would miss another mod's)
	private static final ResourceLocation SHIELD_ATLAS = new ResourceLocation("textures/atlas/shield_patterns.png");
	private static final Material WHITE = new Material(SHIELD_ATLAS,
			new ResourceLocation("originclient", "entity/shield_tint"));

	/** Set by the first exception in any hook: shields then stay vanilla until restart. */
	private static boolean broken = false;
	/** ARGB for the held shield being drawn right now, 0 = no tint. Render thread only. */
	private static int tint = 0;

	private ShieldTint() {
	}

	/** Called once at start-up, before the atlases are stitched: puts the white sprite on the shield sheet. */
	public static void register() {
		net.fabricmc.fabric.api.event.client.ClientSpriteRegistryCallback.event(SHIELD_ATLAS)
				.register((atlas, registry) -> registry.register(WHITE.texture()));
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
		if (event == SHIELD_DISABLED && p instanceof Holder) {
			((Holder) p).originclient$shieldBrokenAt(p.tickCount + 1);
		}
	}

	/** A held item is about to be drawn: decides the tint for it. */
	public static void begin(LivingEntity holder, ItemStack stack) {
		tint = 0;
		if (broken || stack.getItem() != Items.SHIELD || !(holder instanceof Player) || !Mods.on(MOD) || !knockedOut((Player) holder, stack)) {
			return;
		}
		tint = OriginColorPicker.liveColor(MOD, "color");
	}

	public static void end() {
		tint = 0;
	}

	private static boolean knockedOut(Player p, ItemStack shield) {
		if (p == Minecraft.getInstance().player) {
			return p.getCooldowns().isOnCooldown(shield.getItem());
		}
		if (!(p instanceof Holder)) {
			return false;
		}
		Holder h = (Holder) p;
		if (h.originclient$shieldBrokenAt() == 0) {
			return false;
		}
		int age = p.tickCount + 1 - h.originclient$shieldBrokenAt();
		boolean raised = age > SETTLE_TICKS && p.isUsingItem() && p.getUseItem().getItem() == Items.SHIELD;
		if (age < 0 || age >= DISABLED_TICKS || raised) {
			h.originclient$shieldBrokenAt(0);
			return false;
		}
		return true;
	}

	/** The shield model was just drawn: the colour goes over it, at the same place. */
	public static void draw(ItemStack stack, ShieldModel model, PoseStack ps, MultiBufferSource buffers, int light, int overlay) {
		if (tint >>> 24 == 0 || stack.getItem() != Items.SHIELD) {
			return;
		}
		ps.pushPose();
		try {
			ps.scale(1F, -1F, -1F);   // vanilla's own flip for the shield model
			VertexConsumer vc = WHITE.sprite().wrap(buffers.getBuffer(Sheets.shieldSheet()));
			float a = (tint >>> 24) / 255f, r = (tint >> 16 & 255) / 255f, g = (tint >> 8 & 255) / 255f, b = (tint & 255) / 255f;
			model.handle().render(ps, vc, light, overlay, r, g, b, a);
			model.plate().render(ps, vc, light, overlay, r, g, b, a);
		} finally {
			ps.popPose();
		}
	}
}
