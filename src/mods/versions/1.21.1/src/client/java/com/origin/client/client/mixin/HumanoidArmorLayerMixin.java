package com.origin.client.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.origin.client.client.mods.HitColor;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Hit Color -> Color Armor. 1.21.1 shape (source-verified):
//   renderArmorPiece(PoseStack, MultiBufferSource, T entity, EquipmentSlot, int light, A model)
//     -> renderModel(PoseStack, MultiBufferSource, int light, A model, int color, ResourceLocation)
// renderModel never sees the entity, so renderArmorPiece's HEAD records whether
// the wearer is mid-flash, and renderModel's colour argument (the 2nd int: light
// is the 1st) is tinted on the way in. Trims and the enchant glint are left alone.
// 1.7 Animations' Red Armor Flash: a tint can only darken, so diamond armor went dark teal instead of
// red. renderModel's RenderType.armorCutoutNoCull(texture) (its shader has no hurt overlay) becomes the
// entity type with the same depth offset, and OverlayTexture.NO_OVERLAY the player's own hurt overlay,
// so armor turns red with the player. If that stops applying, armor keeps its normal colour.
// T erases to LivingEntity and A to HumanoidModel.
@Mixin(HumanoidArmorLayer.class)
public class HumanoidArmorLayerMixin {

	@Inject(method = "renderArmorPiece", at = @At("HEAD"))
	private void originclient$recordHurt(PoseStack poseStack, MultiBufferSource buffer, LivingEntity entity,
										 EquipmentSlot slot, int light, HumanoidModel<?> model, CallbackInfo ci) {
		HitColor.armorHurt = entity.hurtTime > 0 || entity.deathTime > 0;
	}

	@WrapOperation(method = "renderModel", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/RenderType;armorCutoutNoCull(Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/client/renderer/RenderType;"))
	private RenderType originclient$redArmorType(ResourceLocation texture, Operation<RenderType> original) {
		return HitColor.oldRedArmor() ? RenderType.entityCutoutNoCullZOffset(texture) : original.call(texture);
	}

	@ModifyExpressionValue(method = "renderModel", at = @At(value = "FIELD",
			target = "Lnet/minecraft/client/renderer/texture/OverlayTexture;NO_OVERLAY:I"))
	private int originclient$redArmorOverlay(int none) {
		return HitColor.oldRedArmor() ? OverlayTexture.pack(0.0F, true) : none;
	}

	@ModifyVariable(method = "renderModel", at = @At("HEAD"), ordinal = 1, argsOnly = true)
	private int originclient$tintArmor(int color) {
		return HitColor.tintArmor(color);
	}
}
