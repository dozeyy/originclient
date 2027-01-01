package com.origin.client.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.special.ShieldSpecialRenderer;
import net.minecraft.client.resources.model.MaterialSet;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, the colour itself. 1.21.11 ShieldSpecialRenderer (bytecode-verified):
//   public void submit(DataComponentMap, ItemDisplayContext, PoseStack, SubmitNodeCollector, int light, int overlay,
//       boolean foil, int outline)
//     pushPose; scale(1,-1,-1); handle + plate + banner patterns; popPose; return. So at TAIL the pose is back.
// The full descriptor, because a bridge submit(Object, ...) exists too.
// If it stops applying: no shield is ever tinted.
@Mixin(ShieldSpecialRenderer.class)
public class ShieldTintDrawMixin {
	@Shadow
	@Final
	private MaterialSet materials;
	@Shadow
	@Final
	private ShieldModel model;

	@Inject(method = "submit(Lnet/minecraft/core/component/DataComponentMap;Lnet/minecraft/world/item/ItemDisplayContext;"
			+ "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IIZI)V", at = @At("TAIL"))
	private void originclient$shieldTintDraw(DataComponentMap components, ItemDisplayContext ctx, PoseStack ps, SubmitNodeCollector out,
											 int light, int overlay, boolean foil, int outline, CallbackInfo ci) {
		try {
			ShieldTint.submit(model, materials, ps, out, light, overlay);
		} catch (Throwable t) {
			ShieldTint.fail("tint draw", t);
		}
	}
}
