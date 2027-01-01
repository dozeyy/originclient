package com.origin.client.client.mods;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.origin.client.client.mixin.GameRendererAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;

// Motion Blur: previous-frame accumulation post chains (the classic
// "phosphor" technique) loaded through vanilla's own post-effect pipeline.
// 1.21.11 note: the old private loadEffect + live "Amount" uniform are gone
// (PostChain uniforms are baked per pass now), so the 0..10 slider maps onto
// the ten baked chains, one per notch (motion_blur_1..10.json) instead of one
// live-uniform chain. A baked Blend is right at 60 fps only, so PostPassBlurMixin has feed()
// write the real one into the pass's own uniform buffer each frame (the baked value stays if
// that ever fails). Fully guarded: if the shader fails on some driver, the
// feature silently no-ops.
public final class MotionBlur {
	// Each chain's Blend is 1.21.1's live curve at 60 fps (exp(-dt/tau), tau = notch/10 * 0.2 s):
	// 0.43 at 1 up to 0.92 at 10, so every notch is a real step, as on 1.21.1 (JP-3).
	private static final ResourceLocation[] EFFECTS = {
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_1"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_2"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_3"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_4"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_5"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_6"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_7"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_8"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_9"),
			ResourceLocation.fromNamespaceAndPath("originclient", "motion_blur_10"),
	};

	private static int loadedStep = 0; // 0 = off, 1..10 = the slider notch's chain
	private static boolean broken = false;

	/** The slider, read once a tick; feed() runs every frame. */
	private static double liveAmount = 0;
	private static long lastNanos = 0L;
	private static boolean feedBroken = false;
	/** Blend, the block's one float (vanilla makes that buffer exactly 4 bytes), reused every frame. */
	private static final ByteBuffer BLOCK = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());

	// Dev shots only: the frame time and the Blend it gave, twice a second into run.log.
	private static final boolean DEV_LOG = System.getenv("ORIGIN_SHOTS_SET") != null;
	private static long devLogAt = 0L;

	private MotionBlur() {
	}

	public static void tick(Minecraft mc) {
		double amount = (!broken && Mods.on("motionblur")) ? Mods.num("motionblur", "amount") : 0;
		liveAmount = amount;
		// 0..10 slider -> off, or the chain baked for that notch
		int step = amount < 0.5 || mc.level == null ? 0 : (int) Math.min(10, Math.round(amount));

		// The game empties the post-effect slot by itself (F5 and spectating a mob go
		// through checkEntityPostEffect). Watch the slot, not just our own flag, so
		// the blur comes back once it is free again (a plain id swap, no reload).
		ResourceLocation current = mc.gameRenderer.currentPostEffect();
		if (loadedStep != 0 && !EFFECTS[loadedStep - 1].equals(current)) {
			loadedStep = 0;
		}
		if (step == loadedStep) {
			return;
		}
		try {
			if (step == 0) {
				if (isOurs(current)) {
					((GameRendererAccessor) mc.gameRenderer).originclient$clearPostEffect();
				}
			} else {
				if (current != null && !isOurs(current)) {
					return;   // vanilla's creeper/spider/enderman view (or another mod) owns the slot: wait
				}
				((GameRendererAccessor) mc.gameRenderer).originclient$setPostEffect(EFFECTS[step - 1]);
			}
			loadedStep = step;
		} catch (Throwable t) {
			broken = true;
			loadedStep = 0;
			try { ((GameRendererAccessor) mc.gameRenderer).originclient$clearPostEffect(); } catch (Throwable ignored) { }
			com.origin.client.OriginClient.LOGGER.warn("Motion blur shader failed to load; feature disabled this session", t);
		}
	}

	/** Is this post pass one that blends the last frame (its name is the chain's id + a pass number)? */
	public static boolean isBlurPass(String passName) {
		return passName != null && passName.startsWith("originclient:motion_blur_");
	}

	/** PostPassBlurMixin, each frame before the blur pass is queued: this frame's Blend, from its real length. */
	public static void feed(Map<String, GpuBuffer> uniforms) {
		GpuBuffer buffer = feedBroken ? null : uniforms.get("BlendConfig");
		if (buffer == null || liveAmount <= 0) {
			return;   // the blit passes have no BlendConfig
		}
		try {
			long now = System.nanoTime();
			double seconds = BlurTrail.seconds(lastNanos, now);
			lastNanos = now;
			if ((buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) {
				throw new IllegalStateException("the Blend buffer can't be written");
			}
			float blend = BlurTrail.blend(seconds, liveAmount);
			BLOCK.clear();
			BLOCK.putFloat(0, blend);
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(), BLOCK);
			if (DEV_LOG && now - devLogAt > 500_000_000L) {
				devLogAt = now;
				com.origin.client.OriginClient.LOGGER.info("[dev-shots] motion blur: frame {} ms, blend {}",
						String.format(java.util.Locale.ROOT, "%.1f", seconds * 1000), String.format(java.util.Locale.ROOT, "%.3f", blend));
			}
		} catch (Throwable t) {
			feedBroken = true;
			com.origin.client.OriginClient.LOGGER.warn("Motion blur can't follow the frame rate; it keeps its 60 fps strength", t);
		}
	}

	private static boolean isOurs(ResourceLocation id) {
		for (ResourceLocation e : EFFECTS) {
			if (e.equals(id)) {
				return true;
			}
		}
		return false;
	}
}
