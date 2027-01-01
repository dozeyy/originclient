package com.origin.client.client.mixin;

import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, whose shield it is. 26.1 to 26.3 ItemModelResolver (bytecode-verified):
//   public void updateForTopItem(ItemStackRenderState, ItemStack, ItemDisplayContext, Level, ItemOwner, int seed)
//     clears the state first, then fills it; one return at the end. Every held item goes through it each frame:
//     first person (26.1/26.2 ItemInHandRenderer.renderItem, 26.3 FirstPersonHandsAndItems.extractRenderState) and
//     third person (updateForLiving).
// If it stops applying: no shield is ever tinted.
@Mixin(ItemModelResolver.class)
public class ShieldTintResolveMixin {
	@Inject(method = "updateForTopItem", at = @At("TAIL"))
	private void originclient$shieldTintResolve(ItemStackRenderState state, ItemStack stack, ItemDisplayContext ctx,
												Level level, ItemOwner owner, int seed, CallbackInfo ci) {
		try {
			if (owner != null) {
				ShieldTint.resolve((ShieldTint.Tinted) state, stack, ctx, owner.asLivingEntity());
			}
		} catch (Throwable t) {
			ShieldTint.fail("held shield check", t);
		}
	}
}
