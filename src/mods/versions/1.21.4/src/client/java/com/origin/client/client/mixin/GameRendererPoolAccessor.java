package com.origin.client.client.mixin;

import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// The pool vanilla's own menu blur takes its scratch picture from (GameRenderer.resourcePool, private final,
// javap-verified 1.21.4). render/TitleBlur uses the same one: vanilla ages and frees what is in it.
// If it stops applying: TitleBlur gives up and vanilla's full-size blur runs, same look.
@Mixin(GameRenderer.class)
public interface GameRendererPoolAccessor {
	@Accessor("resourcePool")
	CrossFrameResourcePool originclient$resourcePool();
}
