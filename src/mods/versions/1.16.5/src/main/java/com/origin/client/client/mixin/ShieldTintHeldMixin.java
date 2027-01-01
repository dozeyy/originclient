package com.origin.client.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, whose shield is being drawn. 1.16.5 ItemInHandRenderer (bytecode-verified):
//   public void renderItem(LivingEntity, ItemStack, ItemTransforms.TransformType, boolean leftHand, PoseStack,
//       MultiBufferSource, int light)
// Every held item goes through it: first person (renderArmWithItem, and 1.7 Animations' own draw) and
// third person (ItemInHandLayer). HEAD always resets the tint, so one left by a throw can't leak.
// If it stops applying: no shield is ever tinted.
@Mixin(ItemInHandRenderer.class)
public class ShieldTintHeldMixin {

	@Inject(method = "renderItem", at = @At("HEAD"))
	private void originclient$shieldTintBegin(LivingEntity holder, ItemStack stack, ItemTransforms.TransformType ctx, boolean leftHand,
											  PoseStack ps, MultiBufferSource buffers, int light, CallbackInfo ci) {
		try {
			ShieldTint.begin(holder, stack);
		} catch (Throwable t) {
			ShieldTint.fail("held shield check", t);
		}
	}

	@Inject(method = "renderItem", at = @At("RETURN"))
	private void originclient$shieldTintEnd(CallbackInfo ci) {
		ShieldTint.end();
	}
}
