package com.origin.client.client.mixin;

import com.origin.client.client.mods.MotionBlur;
import net.minecraft.client.renderer.PostChainConfig;
import net.minecraft.client.renderer.PostPass;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

// Motion Blur follows the frame rate. A post pass sets its uniforms from the chain file's list each
// time it draws, so the blur's Blend was right at 60 fps only. Origin's own blur pass gets a list
// that answers with this frame's value (MotionBlur.live). Every other pass (vanilla's, other mods')
// is untouched. If this stops applying, the baked 60 fps value stays.
@Mixin(PostPass.class)
public abstract class PostPassBlurMixin {
	@Shadow
	@Final
	private String name;

	@Shadow
	@Final
	@Mutable
	private List<PostChainConfig.Uniform> uniforms;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void originclient$liveUniforms(CallbackInfo ci) {
		if (MotionBlur.isBlurPass(this.name)) {
			this.uniforms = MotionBlur.live(this.uniforms);
		}
	}

	@Inject(method = "addToFrame", at = @At("HEAD"))
	private void originclient$liveBlend(CallbackInfo ci) {
		if (MotionBlur.isBlurPass(this.name)) {
			MotionBlur.nextFrame();
		}
	}
}
