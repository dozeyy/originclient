package com.origin.client.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.origin.client.client.mixin.GameRendererPoolAccessor;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.repository.BuiltInPackSource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Vanilla's menu blur over the out-of-world panorama, run on a smaller copy of the picture.
 *
 * <p>Why: vanilla's chain is six full-screen passes every frame, and on the title screen that was most of
 * the frame (sweep 2026-12-31: title frame 5x the mod menu's). A blurred picture holds no fine detail, so
 * the same chain on a copy about 2.2 times smaller, stretched back, gives the same picture for about a
 * tenth of the shader work.
 *
 * <p>How the look stays the same: vanilla's three box blurs of radius R spread the picture by
 * R(R+1) px² (each pass really runs at the full radius: the 0.5 / 0.25 multipliers in blur.json sit
 * inside the BlurDir entry, where the chain's reader drops them). The copy uses a smaller whole radius r, and
 * its size is chosen so that r's spread, scaled back up, is exactly that; 0.2 is what the shrink and the
 * stretch add themselves. Checked on Origin's own panorama at 1920x1080, radius 5: 99% of the colour values
 * within 1 of 255. Plainly halving both is not the same look (the radius rounds).
 *
 * <p>PER-VERSION 1.21.2+: a PostChain runs on any target it is handed and sizes its scratch picture to it, so this
 * is vanilla's own chain with the copy as its target, not a second chain as on 1.21.1.
 *
 * <p>Vanilla's own blur runs instead (this returns false) for radius 0-2, when a resource pack or mod
 * brings its own blur files, with a blur mod installed, or after any failure here. Render thread only.
 */
final class TitleBlur {
	private TitleBlur() {
	}

	/** GameRenderer.BLUR_POST_CHAIN_ID; its file is post_effect/blur.json. */
	private static final ResourceLocation CHAIN = ResourceLocation.withDefaultNamespace("blur");
	/** The chain and every file it runs: a pack's own version may look different on the smaller copy. */
	private static final ResourceLocation[] FILES = {
			ResourceLocation.withDefaultNamespace("post_effect/blur.json"),
			ResourceLocation.withDefaultNamespace("shaders/post/box_blur.json"),
			ResourceLocation.withDefaultNamespace("shaders/post/box_blur.fsh"),
			ResourceLocation.withDefaultNamespace("shaders/post/blur.vsh"),
	};
	/** Blur+ and its fork Blur Perfected (both have the id "blur") hook the screen's and the game's blur
	 *  methods, which this class skips, so with either one installed those methods must run. */
	private static final boolean BLUR_MOD = FabricLoader.getInstance().isModLoaded("blur");
	/** Shrinking further than this would skip pixels: the copy is one linear blit. */
	private static final double MAX_SHRINK = 2.5;

	private static boolean broken = false;
	private static RenderTarget small;
	private static PostChain filesSeen;     // FILES were checked for this one (a reload makes a new chain): not per frame
	private static boolean vanillaFiles;

	/** Blurs the main target in place. False = nothing was drawn, run vanilla's blur. */
	static boolean draw() {
		if (broken || BLUR_MOD) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		int radius = mc.options.getMenuBackgroundBlurriness();
		if (radius < 3) {
			return false;
		}
		PostChain chain = mc.getShaderManager().getPostChain(CHAIN, LevelTargetBundle.MAIN_TARGETS);   // cached by vanilla
		if (chain == null) {
			return false;
		}
		if (filesSeen != chain) {
			filesSeen = chain;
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
		RenderTarget main = mc.getMainRenderTarget();
		int w = Math.max(1, (int) Math.round(main.width / shrink)), h = Math.max(1, (int) Math.round(main.height / shrink));
		try {
			if (small == null || small.width != w || small.height != h) {
				release();
				small = new TextureTarget(w, h, false);
			}
			blit(main, small);
			chain.setUniform("Radius", r);
			chain.process(small, ((GameRendererPoolAccessor) mc.gameRenderer).originclient$resourcePool());
			blit(small, main);
			main.bindWrite(true);   // and the full-size viewport: the chain left the copy's
			// Vanilla's last pass clears the main target's depth too; what draws next counts on it.
			RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT);
			return true;
		} catch (Throwable t) {
			broken = true;
			release();
			main.bindWrite(true);
			com.origin.client.OriginClient.LOGGER.warn("Origin title blur failed; vanilla's blur for this session", t);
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

	private static void release() {
		if (small != null) {
			small.destroyBuffers();
			small = null;
		}
	}

	private static void blit(RenderTarget from, RenderTarget to) {
		GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from.frameBufferId);
		GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to.frameBufferId);
		GlStateManager._glBlitFrameBuffer(0, 0, from.width, from.height, 0, 0, to.width, to.height,
				GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
	}
}
