package com.origin.client.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.origin.client.client.render.TitleBlur;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.PostChain;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

// Target: the one call in GameRenderer.processBlurEffect that runs the menu blur chain.
// Why: out of a world the same blur runs on a smaller copy (render/TitleBlur, which says when it steps aside).
// Wrapping the call, not the method, keeps a mod that cancels or replaces the whole blur in charge.
// If it stops applying: vanilla's blur, the same look, a slower title screen.
@Mixin(GameRenderer.class)
public class GameRendererBlurMixin {
	@WrapOperation(method = "processBlurEffect", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/PostChain;process(Lcom/mojang/blaze3d/pipeline/RenderTarget;Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;)V"))
	private void originclient$titleBlur(PostChain chain, RenderTarget target, GraphicsResourceAllocator pool, Operation<Void> original) {
		if (!TitleBlur.draw(chain, target, pool)) {
			original.call(chain, target, pool);
		}
	}
}
