package com.origin.client.client.mixin;

import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, from the resolved item to its drawing. 26.1 to 26.3 ItemStackRenderState (bytecode-verified):
//   public void clear()   -- before every reuse of the state
//   public void submit(PoseStack, SubmitNodeCollector, int light, int overlay, int outline)
//     calls the special renderers (ShieldSpecialRenderer.submit) directly, so a value set for its length is theirs.
// If it stops applying: no shield is ever tinted.
@Mixin(ItemStackRenderState.class)
public class ShieldTintStateMixin implements ShieldTint.Tinted {
	@Unique
	private int originclient$shieldTint;

	@Override
	public void originclient$shieldTint(int argb) {
		originclient$shieldTint = argb;
	}

	@Inject(method = "clear", at = @At("HEAD"))
	private void originclient$shieldTintClear(CallbackInfo ci) {
		originclient$shieldTint = 0;
	}

	@Inject(method = "submit", at = @At("HEAD"))
	private void originclient$shieldTintBegin(CallbackInfo ci) {
		ShieldTint.drawing(originclient$shieldTint);
	}

	@Inject(method = "submit", at = @At("RETURN"))
	private void originclient$shieldTintEnd(CallbackInfo ci) {
		ShieldTint.drawing(0);
	}
}
