package com.origin.client.client.mixin.world;

import com.origin.client.client.OriginScreenBench;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Dev-only frame timing (OriginScreenBench, dev-shots set=screens). Target: Minecraft.runGameLoop, one call
// per frame: HEAD = frame start, updateCameraAndRender = the render, updateDisplay = the buffer swap.
// Every handler is one static-final check when off; a moved target only loses that number.
@Mixin(Minecraft.class)
public abstract class ScreenBenchMixin {
	@Inject(method = "runGameLoop", at = @At("HEAD"))
	private void originclient$benchFrame(CallbackInfo ci) {
		OriginScreenBench.frame();
	}

	@Inject(method = "runGameLoop", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;updateCameraAndRender(FJ)V"))
	private void originclient$benchRenderBegin(CallbackInfo ci) {
		OriginScreenBench.renderBegin();
	}

	@Inject(method = "runGameLoop", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;updateCameraAndRender(FJ)V", shift = At.Shift.AFTER))
	private void originclient$benchRenderEnd(CallbackInfo ci) {
		OriginScreenBench.renderEnd();
	}

	@Inject(method = "runGameLoop", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateDisplay()V"))
	private void originclient$benchSwapBegin(CallbackInfo ci) {
		OriginScreenBench.swapBegin();
	}

	@Inject(method = "runGameLoop", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateDisplay()V", shift = At.Shift.AFTER))
	private void originclient$benchSwapEnd(CallbackInfo ci) {
		OriginScreenBench.swapEnd();
	}
}
