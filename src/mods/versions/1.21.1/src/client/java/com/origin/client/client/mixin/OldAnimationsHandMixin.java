package com.origin.client.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.client.mods.OldAnimations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.7 Animations, first person. 1.21.1 shapes (source-verified):
//   private void renderArmWithItem(AbstractClientPlayer, float partial, float pitch, InteractionHand,
//       float swing, ItemStack, float equip, PoseStack, MultiBufferSource, int light)
//     -> HEAD, cancellable: OldAnimations draws flat items, the sword block and the eat/bow poses
//        itself and cancels; anything it doesn't handle falls through to vanilla untouched.
//   tick(): float f = localPlayer.getAttackStrengthScale(1.0F); mainHandHeight eases to f*f*f
//     -> forced to 1 for No Hit Dip (1.7 had no attack cooldown, so the hand never dipped).
//   tick(): if (ItemStack.matches(mainHandItem, held)) mainHandItem = held;  (same for the off hand)
//     and a hand whose item isn't the held one drops and comes back. matches() compares count and
//     damage, so a server's slot update after a hit dipped the hand -> the same item in the same
//     hotbar slot counts as a match (No Hit Dip). Changing slots still dips like vanilla.
// If any stops applying, the hand simply looks vanilla (defaultRequire 0, fail-soft).
@Mixin(ItemInHandRenderer.class)
public class OldAnimationsHandMixin {
	@Shadow private ItemStack mainHandItem;
	@Shadow @Final private Minecraft minecraft;
	/** The hotbar slot mainHandItem was last seen in; a slot change mid-dip must not end the dip. */
	@Unique private int originclient$slot = -1;

	@Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
	private void originclient$oldHand(AbstractClientPlayer player, float partial, float pitch, InteractionHand hand,
									  float swing, ItemStack stack, float equip, PoseStack ps,
									  MultiBufferSource buffers, int light, CallbackInfo ci) {
		try {
			if (OldAnimations.renderFirstPerson((ItemInHandRenderer) (Object) this, player, partial, hand, swing,
					stack, equip, ps, buffers, light)) {
				ci.cancel();
			}
		} catch (Throwable t) {
			OldAnimations.fail("first-person hand", t);
		}
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/world/item/ItemStack;matches(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean originclient$keepMainItem(ItemStack held, ItemStack now, Operation<Boolean> original) {
		return original.call(held, now) || minecraft.player.getInventory().selected == originclient$slot
				&& OldAnimations.sameHeldItem(held, now);
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE", ordinal = 1,
			target = "Lnet/minecraft/world/item/ItemStack;matches(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean originclient$keepOffItem(ItemStack held, ItemStack now, Operation<Boolean> original) {
		return original.call(held, now) || OldAnimations.sameHeldItem(held, now);
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void originclient$heldSlot(CallbackInfo ci) {
		try {
			if (mainHandItem == minecraft.player.getMainHandItem()) {
				originclient$slot = minecraft.player.getInventory().selected;
			}
		} catch (Throwable t) {
			OldAnimations.fail("held slot", t);
		}
	}

	@ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/player/LocalPlayer;getAttackStrengthScale(F)F"))
	private float originclient$noHitDip(float strength) {
		return OldAnimations.on("noHitDip") ? 1.0F : strength;
	}
}
