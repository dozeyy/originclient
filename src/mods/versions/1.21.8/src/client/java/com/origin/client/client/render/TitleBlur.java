package com.origin.client.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.origin.client.OriginClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.repository.BuiltInPackSource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.util.OptionalInt;

/**
 * Vanilla's menu blur over the out-of-world panorama, run on a smaller copy of the picture.
 *
 * <p>Why: vanilla's chain is six full-screen passes every frame, and on the title screen that is most of
 * the frame. A blurred picture holds no fine detail, so the same chain on a copy about 2.2 times smaller,
 * stretched back, gives the same picture for about a tenth of the shader work.
 *
 * <p>How the look stays the same: vanilla's three box blurs of radius R spread the picture by R(R+1) px².
 * The copy uses a smaller whole radius r, and its size is chosen so that r's spread, scaled back up, is
 * exactly that; 0.2 is what the shrink and the stretch add themselves. Plainly halving both is not the
 * same look (the radius rounds).
 *
 * <p>Vanilla's own blur runs instead (this returns false) for radius 0-2, when a resource pack or mod
 * brings its own blur files, with a blur mod installed, or after any failure here. Render thread only.
 *
 * <p>PER-VERSION DELTA (1.21.6+, cf. 1.21.1): screens only ask for the blur (blurBeforeThisStratum) and the
 * GUI renderer runs it later through GameRenderer.processBlurEffect, so that is the hook
 * (GameRendererBlurMixin). The radius is a frame-wide uniform (Globals MenuBlurRadius) unless the chain
 * names its own, so each small radius has its own chain: post_effect/title_blur_1..4.json, vanilla's
 * blur.json with Radius filled in. A chain sizes its targets from the target it is given.
 */
public final class TitleBlur {
	private TitleBlur() {
	}

	/** The chain and every file it runs: a pack's own version may look different on the smaller copy. */
	private static final ResourceLocation[] FILES = {
			ResourceLocation.withDefaultNamespace("post_effect/blur.json"),
			ResourceLocation.withDefaultNamespace("shaders/post/box_blur.fsh"),
			ResourceLocation.withDefaultNamespace("shaders/post/blur.vsh"),
			ResourceLocation.withDefaultNamespace("shaders/include/globals.glsl"),
	};
	/** title_blur_1..4.json, by radius - 1. Vanilla's slider stops at 10, which needs 4. */
	private static final ResourceLocation[] CHAINS = new ResourceLocation[4];

	static {
		for (int i = 0; i < CHAINS.length; i++) {
			CHAINS[i] = ResourceLocation.fromNamespaceAndPath("originclient", "title_blur_" + (i + 1));
		}
	}

	/** Blur+ and its fork Blur Perfected (both have the id "blur") change the blur themselves. */
	private static final boolean BLUR_MOD = FabricLoader.getInstance().isModLoaded("blur");
	/** Shrinking further than this would skip pixels: the copy is one linear blit. */
	private static final double MAX_SHRINK = 2.5;

	private static boolean broken = false;
	private static boolean told = false;
	private static TextureTarget small;
	private static PostChain filesSeen;     // FILES were checked for this one: once per reload, not per frame
	private static boolean vanillaFiles;

	/** Blurs `main` in place where `vanilla` would have. False = nothing was drawn, run vanilla's blur. */
	public static boolean draw(PostChain vanilla, RenderTarget main, GraphicsResourceAllocator pool) {
		if (broken || BLUR_MOD) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null) {
			return false;
		}
		try {
			int radius = mc.options.getMenuBackgroundBlurriness();
			if (radius < 3) {
				return false;
			}
			if (filesSeen != vanilla) {
				filesSeen = vanilla;
				vanillaFiles = allFromVanilla(mc.getResourceManager());
			}
			if (!vanillaFiles) {
				return false;
			}
			int r = 1;
			double shrink = shrink(radius, r);
			while (shrink > MAX_SHRINK) {
				shrink = shrink(radius, ++r);
			}
			if (r > CHAINS.length) {
				return false;
			}
			PostChain chain = mc.getShaderManager().getPostChain(CHAINS[r - 1], LevelTargetBundle.MAIN_TARGETS);
			if (chain == null) {
				throw new IllegalStateException("no chain " + CHAINS[r - 1]);
			}
			int w = Math.max(1, (int) Math.round(main.width / shrink)), h = Math.max(1, (int) Math.round(main.height / shrink));
			if (small == null) {
				small = new TextureTarget("origin_title_blur", w, h, false);
			} else if (small.width != w || small.height != h) {
				small.resize(w, h);
			}
			blit(main, small);
			chain.process(small, pool);
			blit(small, main);
			if (!told) {
				told = true;
				OriginClient.LOGGER.info("Origin title blur: on a {}x{} copy, radius {} for {}", w, h, r, radius);
			}
			return true;
		} catch (Throwable t) {
			broken = true;
			if (small != null) {
				small.destroyBuffers();
				small = null;
			}
			OriginClient.LOGGER.warn("Origin title blur failed; vanilla's blur for this session", t);
			return false;
		}
	}

	private static boolean allFromVanilla(ResourceManager resources) {
		for (ResourceLocation file : FILES) {
			var found = resources.getResource(file);
			if (found.isEmpty() || !BuiltInPackSource.VANILLA_ID.equals(found.get().sourcePackId())) {
				return false;
			}
		}
		return true;
	}

	private static double shrink(int radius, int r) {
		return Math.sqrt(radius * (radius + 1) / (r * (r + 1) + 0.2));
	}

	/** The whole of `from` stretched over the whole of `to`, smoothed. */
	private static void blit(RenderTarget from, RenderTarget to) {
		from.setFilterMode(FilterMode.LINEAR);   // the filter is the texture's own here; back to nearest like vanilla's passes
		var indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
		var indexBuffer = indices.getBuffer(6);   // before the pass opens: it may have to upload
		try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Origin title blur",
				to.getColorTextureView(), OptionalInt.empty())) {
			pass.setPipeline(RenderPipelines.TRACY_BLIT);   // vanilla's plain full-target copy: no blending, no depth
			RenderSystem.bindDefaultUniforms(pass);
			pass.bindSampler("InSampler", from.getColorTextureView());
			// this era's pipeline wants vanilla's screen quad (RenderTarget.blitAndBlendToTexture); 1.21.9+ draws without one
			pass.setVertexBuffer(0, RenderSystem.getQuadVertexBuffer());
			pass.setIndexBuffer(indexBuffer, indices.type());
			pass.drawIndexed(0, 0, 6, 1);
		} finally {
			from.setFilterMode(FilterMode.NEAREST);
		}
	}
}
