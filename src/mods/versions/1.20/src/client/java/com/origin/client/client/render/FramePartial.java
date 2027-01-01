package com.origin.client.client.render;

import net.minecraft.client.Minecraft;

/**
 * How far this frame is between two ticks (0..1), for blending positions and the time of day. Stands still while
 * the game is paused, like the value vanilla draws the world with.
 *
 * Minecraft.getFrameTime() is the raw timer here: it keeps cycling behind the single-player pause menu while
 * runTick hands GameRenderer.render a frozen copy, so marks blended with it slid back and forth. (1.21's
 * DeltaTracker freezes by itself.)
 *
 * GameRendererFrameMixin calls get() at the start of every frame. runTick advances the timer before drawing and
 * only decides on pausing after it, so the value remembered by the last unpaused frame is exactly vanilla's own
 * frozen one, also for a pause right after joining.
 */
public final class FramePartial {
	private static float last = 1f;   // 1 = the current position, until the first frame

	private FramePartial() {
	}

	public static float get() {
		Minecraft mc = Minecraft.getInstance();
		if (!mc.isPaused()) {
			last = mc.getFrameTime();
		}
		return last;
	}
}
