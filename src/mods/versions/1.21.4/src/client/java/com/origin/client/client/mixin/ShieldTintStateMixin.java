package com.origin.client.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.client.ext.ShieldTintState;
import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, the colour on its way from ShieldTintResolveMixin to ShieldTintDrawMixin.
// PER-VERSION 1.21.4 ItemStackRenderState (bytecode-verified):
//   public void clear()  -- a state is reused for item after item, so the colour goes with the rest
//   public void render(PoseStack, MultiBufferSource, int light, int overlay)  -- draws its layers at once
// HEAD always sets the tint, so one left by a throw can't leak into the next item.
// If it stops applying: no shield is ever tinted. Skipped on 1.21.2/1.21.3 (CompatMixinPlugin): no such class there.
@Mixin(ItemStackRenderState.class)
public class ShieldTintStateMixin implements ShieldTintState {
	@Unique
	private int originclient$shieldTint;

	@Inject(method = "clear", at = @At("HEAD"))
	private void originclient$shieldTintClear(CallbackInfo ci) {
		originclient$shieldTint = 0;
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void originclient$shieldTintBegin(PoseStack ps, MultiBufferSource buffers, int light, int overlay, CallbackInfo ci) {
		ShieldTint.begin(originclient$shieldTint);
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void originclient$shieldTintEnd(PoseStack ps, MultiBufferSource buffers, int light, int overlay, CallbackInfo ci) {
		ShieldTint.end();
	}

	@Override
	public int originclient$shieldTint() {
		return originclient$shieldTint;
	}

	@Override
	public void originclient$shieldTint(int argb) {
		originclient$shieldTint = argb;
	}
}
