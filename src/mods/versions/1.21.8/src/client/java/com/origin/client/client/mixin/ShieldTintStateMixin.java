package com.origin.client.client.mixin;

import com.origin.client.client.ext.ShieldTintState;
import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, from the holder to the drawing. 1.21.6-1.21.8 ItemStackRenderState (bytecode-verified):
//   public void clear()                                                      -- ItemModelResolver calls it before every use
//   public void render(PoseStack, MultiBufferSource, int, int)               -- draws every layer, the shield's included
// HEAD always sets the tint, so one left by a throw can't leak into the next item.
// If it stops applying: no shield is ever tinted.
@Mixin(ItemStackRenderState.class)
public class ShieldTintStateMixin implements ShieldTintState {
	@Unique
	private int originclient$shieldTint;

	@Inject(method = "clear", at = @At("HEAD"))
	private void originclient$shieldTintClear(CallbackInfo ci) {
		originclient$shieldTint = 0;
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void originclient$shieldTintBegin(CallbackInfo ci) {
		ShieldTint.drawing(originclient$shieldTint);
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void originclient$shieldTintEnd(CallbackInfo ci) {
		ShieldTint.drawing(0);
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
