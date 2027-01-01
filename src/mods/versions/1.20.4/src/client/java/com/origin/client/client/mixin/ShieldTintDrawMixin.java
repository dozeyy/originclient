package com.origin.client.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.model.ShieldModel;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, the colour itself. 1.20.4 BlockEntityWithoutLevelRenderer (bytecode-verified):
//   public void renderByItem(ItemStack, ItemDisplayContext, PoseStack, MultiBufferSource, int light, int overlay)
//     shield: pushPose; scale(1,-1,-1); base + banner patterns from shieldModel; popPose; then the method's
//     last return, so at TAIL the pose is back to the one the shield was drawn with.
// If it stops applying: no shield is ever tinted.
@Mixin(BlockEntityWithoutLevelRenderer.class)
public class ShieldTintDrawMixin {
	@Shadow
	private ShieldModel shieldModel;

	@Inject(method = "renderByItem", at = @At("TAIL"))
	private void originclient$shieldTintDraw(ItemStack stack, ItemDisplayContext ctx, PoseStack ps, MultiBufferSource buffers,
											 int light, int overlay, CallbackInfo ci) {
		try {
			ShieldTint.draw(stack, shieldModel, ps, buffers, light, overlay);
		} catch (Throwable t) {
			ShieldTint.fail("tint draw", t);
		}
	}
}
