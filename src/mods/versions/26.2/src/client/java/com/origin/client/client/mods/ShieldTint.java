package com.origin.client.client.mods;

import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.OriginClient;
import com.origin.client.client.gui.OriginColorPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Broken Shield Tint: a shield an axe knocked out is red until it works again, in the hands of whoever holds it.
 *
 * When: your own shield for exactly as long as vanilla keeps it on cooldown. Other players' cooldowns are not sent.
 *
 * PER-VERSION DELTA (26.x; 1.21.1 reads entity event 30, which is gone): the one thing the server still tells
 * everybody is the sound. BlocksAttacks.disable plays the shield's own "disabled" sound exactly where its holder
 * stands, so that sound marks the nearest player there who holds a shield that makes it (one who is blocking first).
 * The tint then runs as long as vanilla's own 5 s axe hit, or until they are seen raising a shield again. A shield
 * that wears out makes the same sound on the client itself, not through the server, so it never tints. A server that
 * replaces or mutes that sound gets no tint on other players.
 *
 * Where: a held item is resolved into an ItemStackRenderState first and drawn later. ShieldTintResolveMixin knows the
 * holder and puts the colour on that state, ShieldTintStateMixin hands it over while the state is being drawn, and
 * ShieldTintDrawMixin adds the layer. Shields in inventories, item frames and on the ground have no hand context.
 *
 * How: one more layer in the render type vanilla's banner patterns on shields use (blended, same vertices), from a
 * plain white sprite this mod adds to the shield atlas (assets/minecraft/atlases/shield_patterns.json). So it blends,
 * can't z-fight, and Sodium and Iris treat it like any shield pattern.
 */
public final class ShieldTint {
	public static final String MOD = "shieldtint";
	private static final int DISABLED_TICKS = 100;   // an axe's 5 s, times the shield's own scale
	/** The sound arrives just before the "raised" flag clears, so a raised shield only counts after this. */
	private static final int SETTLE_TICKS = 10;
	private static final double SOUND_REACH_SQ = 1.5 * 1.5;   // a moving player is drawn a little behind the server's spot
	/** Over vanilla's layers: the base is 0, then up to 16 patterns and the enchantment glint. */
	private static final int ORDER = 32;

	private static final SpriteId WHITE = new SpriteId(Sheets.SHIELD_SHEET,
			Identifier.fromNamespaceAndPath("originclient", "entity/shield_tint"));
	private static RenderType layer;

	/** Set by the first exception in any hook: shields then stay vanilla until restart. */
	private static boolean broken = false;
	/** ARGB for the held item being drawn right now, 0 = no tint. Render thread only. */
	private static int tint = 0;

	private ShieldTint() {
	}

	/** On Player (ShieldTintPlayerMixin). Kept on the entity, so it goes away with the player or the world. */
	public interface Holder {
		/** The tickCount its shield works again at, 0 = it works. */
		int originclient$shieldBrokenUntil();

		int originclient$shieldBrokenFrom();

		void originclient$shieldBroken(int from, int until);
	}

	/** On ItemStackRenderState (ShieldTintStateMixin): the tint its item is drawn with, 0 = none. */
	public interface Tinted {
		void originclient$shieldTint(int argb);
	}

	/** Hooks call this from their catch: log once, then the mod stays off. */
	public static void fail(String where, Throwable t) {
		tint = 0;
		if (!broken) {
			broken = true;
			OriginClient.LOGGER.warn("Origin Broken Shield Tint: {} failed, shields stay normal", where, t);
		}
	}

	/** A sound from the server: is it somebody's shield being knocked out? */
	public static void onSound(ClientboundSoundPacket packet) {
		Minecraft mc = Minecraft.getInstance();
		if (broken || mc.level == null) {
			return;
		}
		Player who = null;
		ItemStack shield = ItemStack.EMPTY;
		boolean whoBlocks = false;
		double nearest = 0;
		for (Player p : mc.level.players()) {
			double d = p.distanceToSqr(packet.getX(), packet.getY(), packet.getZ());
			if (d > SOUND_REACH_SQ) {
				continue;
			}
			ItemStack s = disabledBy(packet, p.getMainHandItem()) ? p.getMainHandItem() : p.getOffhandItem();
			if (!disabledBy(packet, s)) {
				continue;
			}
			// (your own shield was lowered by the cooldown packet, which comes first)
			boolean blocks = p == mc.player && p.getCooldowns().isOnCooldown(s)
					|| p.isUsingItem() && p.getUseItem().has(DataComponents.BLOCKS_ATTACKS);
			if (who == null || blocks && !whoBlocks || blocks == whoBlocks && d < nearest) {
				who = p;
				shield = s;
				whoBlocks = blocks;
				nearest = d;
			}
		}
		if (who == null || who == mc.player) {
			return;   // yours follows the real cooldown
		}
		int ticks = Math.round(DISABLED_TICKS * shield.get(DataComponents.BLOCKS_ATTACKS).disableCooldownScale());
		if (ticks > 0 && who instanceof Holder h) {
			h.originclient$shieldBroken(who.tickCount, who.tickCount + ticks);
		}
	}

	private static boolean disabledBy(ClientboundSoundPacket packet, ItemStack stack) {
		var blocks = stack.get(DataComponents.BLOCKS_ATTACKS);
		return blocks != null && blocks.disableSound().isPresent()
				&& blocks.disableSound().get().value().location().equals(packet.getSound().value().location());
	}

	/** An item was resolved for drawing: decides its tint. The state was cleared (no tint) just before. */
	public static void resolve(Tinted state, ItemStack stack, ItemDisplayContext ctx, LivingEntity holder) {
		if (broken || !stack.is(Items.SHIELD) || !(holder instanceof Player p) || !inHand(ctx) || !Mods.on(MOD)
				|| !knockedOut(p, stack)) {
			return;
		}
		state.originclient$shieldTint(OriginColorPicker.liveColor(MOD, "color"));
	}

	private static boolean inHand(ItemDisplayContext ctx) {
		return ctx == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND || ctx == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
				|| ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
	}

	/** That item is about to be drawn, with its tint; 0 once it has been. */
	public static void drawing(int argb) {
		tint = argb;
	}

	private static boolean knockedOut(Player p, ItemStack shield) {
		if (p == Minecraft.getInstance().player) {
			return p.getCooldowns().isOnCooldown(shield);
		}
		if (!(p instanceof Holder h) || h.originclient$shieldBrokenUntil() == 0) {
			return false;
		}
		int age = p.tickCount - h.originclient$shieldBrokenFrom();
		boolean raised = age > SETTLE_TICKS && p.isUsingItem() && p.getUseItem().is(Items.SHIELD);
		if (age < 0 || p.tickCount >= h.originclient$shieldBrokenUntil() || raised) {
			h.originclient$shieldBroken(0, 0);
			return false;
		}
		return true;
	}

	/** The shield model was just submitted: the colour goes over it, at the same place. */
	public static void draw(SpriteGetter sprites, ShieldModel model, PoseStack ps, SubmitNodeCollector out, int light, int overlay) {
		if (tint >>> 24 == 0) {
			return;
		}
		if (layer == null) {
			layer = WHITE.renderType(RenderTypes::bannerPattern);
		}
		out.order(ORDER).submitModel(model, Unit.INSTANCE, ps, layer, light, overlay, tint, sprites.get(WHITE), 0, null);
	}
}
