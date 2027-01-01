package com.origin.client.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.special.ShieldSpecialRenderer;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.component.DataComponentMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, the colour itself. 26.1 to 26.3 ShieldSpecialRenderer (bytecode-verified):
//   public void submit(DataComponentMap, PoseStack, SubmitNodeCollector, int light, int overlay, boolean foil, int outline)
//     base, then the banner patterns and the glint on higher orders, all in the pose it was given; one return.
//   The descriptor is spelled out because a bridge submit(Object, ...) sits beside it.
// If it stops applying: no shield is ever tinted.
@Mixin(ShieldSpecialRenderer.class)
public class ShieldTintDrawMixin {
	@Shadow
	@Final
	private SpriteGetter sprites;
	@Shadow
	@Final
	private ShieldModel model;

	@Inject(method = "submit(Lnet/minecraft/core/component/DataComponentMap;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IIZI)V",
			at = @At("TAIL"))
	private void originclient$shieldTintDraw(DataComponentMap components, PoseStack ps, SubmitNodeCollector out, int light,
											 int overlay, boolean foil, int outline, CallbackInfo ci) {
		try {
			ShieldTint.draw(sprites, model, ps, out, light, overlay);
		} catch (Throwable t) {
			ShieldTint.fail("tint draw", t);
		}
	}
}
