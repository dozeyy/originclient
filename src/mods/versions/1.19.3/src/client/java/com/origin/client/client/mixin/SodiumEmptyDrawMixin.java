package com.origin.client.client.mixin;

import com.llamalad7.mixinextras.injector.WrapWithCondition;
import me.jellysquid.mods.sodium.client.gl.util.MultiDrawBatch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Target: Sodium 0.4.9 me.jellysquid.mods.sodium.client.render.chunk.RegionChunkRenderer
 * .addDrawCall(Lme/jellysquid/mods/sodium/client/gl/util/ElementRange;JI)V, its one
 * MultiDrawBatch.add(pointer, count, baseVertex) call (bytecode 21, javap 2026-12-31).
 * Why: 0.4.9 keeps a 0-index range for every block face a section has no quads for (ChunkBuildBuffers
 * .createMesh tests the index list for null, and it never is), so a region's multi-draw can start with an
 * empty draw. That is legal OpenGL, but Mesa's software renderer (llvmpipe_draw_vbo: "!draws[0].count")
 * then drops the whole multi-draw, and the ground, logs and most full blocks vanish; Mesa's Zink driver
 * corrupted on the same empty draws. Sodium fixed it in 0.4.10 (commit d56ea64, "Avoid creating empty model
 * parts in chunk meshing"), but no later Sodium for 1.19.3 is on Modrinth and Iris 1.5.2 needs 0.4.9. Dropping
 * the empty draws here submits the same geometry 0.4.10 would.
 * What breaks if it stops applying: nothing on normal drivers; on those Mesa drivers (and so in every CI
 * picture) most of the terrain is missing again.
 */
@Pseudo
@Mixin(targets = "me.jellysquid.mods.sodium.client.render.chunk.RegionChunkRenderer", remap = false)
public abstract class SodiumEmptyDrawMixin {
	@WrapWithCondition(method = "addDrawCall", remap = false, at = @At(value = "INVOKE",
			target = "Lme/jellysquid/mods/sodium/client/gl/util/MultiDrawBatch;add(JII)V", remap = false))
	private boolean originclient$skipEmptyDraw(MultiDrawBatch batch, long pointer, int count, int baseVertex) {
		return count > 0;
	}
}
