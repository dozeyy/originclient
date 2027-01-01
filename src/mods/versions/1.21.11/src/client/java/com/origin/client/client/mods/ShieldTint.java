package com.origin.client.client.mods;

import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.OriginClient;
import com.origin.client.client.ext.ShieldTintHolder;
import com.origin.client.client.ext.ShieldTintState;
import com.origin.client.client.gui.OriginColorPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.MaterialSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlocksAttacks;

/**
 * Broken Shield Tint: a shield an axe knocked out is red until it works again, in the hands of whoever holds it.
 *
 * PER-VERSION DELTA (1.21.11), same result as 1.21.1:
 *
 * When: your own shield for exactly as long as vanilla keeps it on cooldown. Other players' cooldowns are not sent,
 * and the entity event 1.21.1 listens to is gone. What does arrive is the shield's own "disabled" sound
 * (BlocksAttacks.disable plays it to everyone near, at the defender). So the player standing at that sound with a
 * shield up is the one: theirs runs 100 ticks (an axe's 5 seconds) times the shield's cooldown scale, or until they are seen
 * raising it again. A shield wearing out makes the same noise, but locally and not by this packet.
 *
 * Where: ShieldTintResolverMixin stores the colour on the held item's render state while the holder is still known,
 * for first and third person alike; ShieldTintStateMixin hands it over while that state is submitted, and
 * ShieldTintDrawMixin adds the layer. Items in slots, frames and on the ground have another display context.
 *
 * How: one more layer in the render type vanilla's banner patterns on shields use (Sheets.shieldSheet: blended, same
 * vertices), from a plain white sprite this mod adds to the shield atlas (assets/minecraft/atlases/shield_patterns.json).
 * So it blends, can't z-fight, and Sodium and Iris treat it like any shield pattern.
 */
public final class ShieldTint {
	public static final String MOD = "shieldtint";
	private static final int DISABLED_TICKS = 100;
	/** The sound arrives just before the "raised" flag clears, so a raised shield only counts after this. */
	private static final int SETTLE_TICKS = 10;
	/** How far from the sound its player may be, squared: they are drawn a little behind where the server has them. */
	private static final double NEAR = 1.5 * 1.5;

	private static final Material WHITE = new Material(Sheets.SHIELD_SHEET,
			Identifier.fromNamespaceAndPath("originclient", "entity/shield_tint"));

	/** Set by the first exception in any hook: shields then stay vanilla until restart. */
	private static boolean broken = false;
	/** ARGB for the held item being submitted right now, 0 = no tint. Render thread only. */
	private static int tint = 0;

	private ShieldTint() {
	}

	/** Hooks call this from their catch: log once, then the mod stays off. */
	public static void fail(String where, Throwable t) {
		tint = 0;
		if (!broken) {
			broken = true;
			OriginClient.LOGGER.warn("Origin Broken Shield Tint: {} failed, shields stay normal", where, t);
		}
	}

	/** A sound from the server, on the game thread. Kept track of with the mod off too, like 1.21.1. */
	public static void onSound(ClientboundSoundPacket packet) {
		Minecraft mc = Minecraft.getInstance();
		if (broken || mc.level == null) {
			return;
		}
		Player at = null;
		double best = NEAR;
		for (Player p : mc.level.players()) {   // yourself too, so your own sound never marks the player next to you
			double d = p.distanceToSqr(packet.getX(), packet.getY(), packet.getZ());
			if (d <= best && p.isUsingItem() && disabledBy(p.getUseItem(), packet.getSound().value())) {
				best = d;
				at = p;
			}
		}
		if (at != null && at != mc.player && at instanceof ShieldTintHolder h) {
			h.originclient$shieldBroken(at.tickCount + 1,
					Math.round(DISABLED_TICKS * at.getUseItem().get(DataComponents.BLOCKS_ATTACKS).disableCooldownScale()));
		}
	}

	private static boolean disabledBy(ItemStack stack, SoundEvent sound) {
		BlocksAttacks blocks = stack.get(DataComponents.BLOCKS_ATTACKS);
		return blocks != null && blocks.disableSound().isPresent()
				&& blocks.disableSound().get().value().location().equals(sound.location());
	}

	/** An item was just prepared for drawing: the tint it gets. */
	public static void prepared(ItemStackRenderState state, ItemStack stack, ItemDisplayContext ctx, ItemOwner owner) {
		if (broken || owner == null || !stack.is(Items.SHIELD) || !inHand(ctx) || !Mods.on(MOD)
				|| !(owner.asLivingEntity() instanceof Player p) || !knockedOut(p, stack)) {
			return;   // the state was cleared first, which also took the last tint off
		}
		((ShieldTintState) state).originclient$shieldTint(OriginColorPicker.liveColor(MOD, "color"));
	}

	private static boolean inHand(ItemDisplayContext ctx) {
		return ctx.firstPerson() || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND || ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
	}

	/** The item that is submitted from here on has this tint (0 = none). */
	public static void submitting(int argb) {
		tint = argb;
	}

	private static boolean knockedOut(Player p, ItemStack shield) {
		if (p == Minecraft.getInstance().player) {
			return p.getCooldowns().isOnCooldown(shield);
		}
		if (!(p instanceof ShieldTintHolder h) || h.originclient$shieldBrokenAt() == 0) {
			return false;
		}
		int age = p.tickCount + 1 - h.originclient$shieldBrokenAt();
		boolean raised = age > SETTLE_TICKS && p.isUsingItem() && p.getUseItem().is(Items.SHIELD);
		if (age < 0 || age >= h.originclient$shieldBrokenFor() || raised) {
			h.originclient$shieldBroken(0, 0);
			return false;
		}
		return true;
	}

	/** The shield model was just submitted: the colour goes over it, at the same place. */
	public static void submit(ShieldModel model, MaterialSet materials, PoseStack ps, SubmitNodeCollector out, int light, int overlay) {
		if (broken || tint >>> 24 == 0) {
			return;
		}
		ps.pushPose();
		try {
			ps.scale(1F, -1F, -1F);   // vanilla's own flip for the shield model
			// order 1: vanilla's shield, its patterns and its enchantment glint are all in order 0, drawn before
			out.order(1).submitModel(model, Unit.INSTANCE, ps, Sheets.shieldSheet(), light, overlay, tint, materials.get(WHITE), 0, null);
		} finally {
			ps.popPose();
		}
	}
}
