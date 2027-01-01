package com.origin.client.client.mixin;

import com.origin.client.client.ext.ShieldTintState;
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

// Broken Shield Tint, whose shield is being drawn. PER-VERSION 1.21.4 ItemModelResolver (bytecode-verified):
//   public void updateForTopItem(ItemStackRenderState, ItemStack, ItemDisplayContext, boolean leftHand, Level,
//       LivingEntity holder, int seed)  -- state.clear() first, then the item's layers
// Every held item is prepared here, in first person (ItemRenderer.renderStatic) and third person (updateForLiving);
// it is the last place that knows the holder. Third person no longer goes through ItemInHandRenderer as on 1.21.1.
// If it stops applying: no shield is ever tinted. Skipped on 1.21.2/1.21.3 (CompatMixinPlugin): no such class there.
@Mixin(ItemModelResolver.class)
public class ShieldTintResolveMixin {

	@Inject(method = "updateForTopItem", at = @At("TAIL"))
	private void originclient$shieldTintResolve(ItemStackRenderState state, ItemStack stack, ItemDisplayContext ctx, boolean leftHand,
												Level level, LivingEntity holder, int seed, CallbackInfo ci) {
		try {
			((ShieldTintState) state).originclient$shieldTint(ShieldTint.tintFor(holder, stack, ctx));
		} catch (Throwable t) {
			ShieldTint.fail("held shield check", t);
		}
	}
}
