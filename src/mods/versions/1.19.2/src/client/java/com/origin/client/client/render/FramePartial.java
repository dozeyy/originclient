package com.origin.client.client.render;

import net.minecraft.client.Minecraft;

/**
 * How far this frame is between two ticks, for blending positions and the time of day.
 * Minecraft.getFrameTime() is the raw timer, which keeps cycling while the game is paused; the game draws the
 * world with its own frozen copy then. So while paused this keeps the last value from before the pause, or
 * markers would shake behind the pause menu.
 */
public final class FramePartial {
	private static float last;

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
