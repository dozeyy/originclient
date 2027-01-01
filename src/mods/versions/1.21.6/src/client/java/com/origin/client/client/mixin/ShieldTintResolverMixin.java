package com.origin.client.client.mixin;

import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, whose shield it is. 1.21.6-1.21.8 ItemModelResolver (bytecode-verified):
//   public void updateForTopItem(ItemStackRenderState, ItemStack, ItemDisplayContext, Level, LivingEntity, int seed)
//     state.clear(); ... one return at the end.
// Every held item is prepared here: first person (ItemInHandRenderer.renderItem) and third person
// (ArmedEntityRenderState, through updateForLiving).
// If it stops applying: no shield is ever tinted.
@Mixin(ItemModelResolver.class)
public class ShieldTintResolverMixin {

	@Inject(method = "updateForTopItem", at = @At("TAIL"))
	private void originclient$shieldTintPrepared(ItemStackRenderState state, ItemStack stack, ItemDisplayContext ctx, Level level,
												 LivingEntity owner, int seed, CallbackInfo ci) {
		try {
			ShieldTint.prepared(state, stack, ctx, owner);
		} catch (Throwable t) {
			ShieldTint.fail("held shield check", t);
		}
	}
}
