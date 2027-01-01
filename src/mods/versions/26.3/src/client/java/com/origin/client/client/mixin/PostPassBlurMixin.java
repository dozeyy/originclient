package com.origin.client.client.mixin;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.origin.client.client.mods.MotionBlur;
import net.minecraft.client.renderer.PostPass;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

// Motion Blur follows the frame rate. Vanilla bakes a post pass's uniforms into read-only buffers
// when the chain loads, so the blur's Blend was right at 60 fps only. Origin's own blur pass gets a
// writable buffer, filled from the real frame time just before the pass is queued. Every other pass
// (vanilla's, other mods') is untouched. If this stops applying, the baked 60 fps value stays.
@Mixin(PostPass.class)
public abstract class PostPassBlurMixin {
	@Shadow
	@Final
	private String name;

	@Shadow
	@Final
	private Map<String, GpuBuffer> customUniforms;

	// `name` is set before the constructor makes the buffers.
	@ModifyArg(method = "<init>", index = 1, at = @At(value = "INVOKE",
			target = "Lcom/mojang/renderpearl/api/device/GpuDevice;createBuffer(Ljava/util/function/Supplier;ILjava/nio/ByteBuffer;)Lcom/mojang/renderpearl/api/buffers/GpuBuffer;"))
	private int originclient$writableBlend(int usage) {
		return MotionBlur.isBlurPass(this.name) ? usage | GpuBuffer.USAGE_COPY_DST : usage;
	}

	@Inject(method = "addToFrame", at = @At("HEAD"))
	private void originclient$liveBlend(CallbackInfo ci) {
		if (MotionBlur.isBlurPass(this.name)) {
			MotionBlur.feed(this.customUniforms);
		}
	}
}
