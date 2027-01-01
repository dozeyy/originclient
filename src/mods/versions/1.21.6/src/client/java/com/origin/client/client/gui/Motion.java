package com.origin.client.client.gui;

/**
 * The time maths every eased scroll and sliding HUD piece shares: plain Java 8, no Minecraft, so every
 * module carries the same file and tools/motion-tests runs it.
 *
 * A per-frame "move 30% of the way" depends on the frame rate: slow at 30 FPS, a snap at 240. The exact
 * curve, 1 - exp(-dt/tau), covers the same ground in the same time at any frame rate.
 */
public final class Motion {
	private Motion() {
	}

	/** Every Origin list scrolls at this speed (ms to cover ~63% of the way); 28% a frame at 60 FPS, as before. */
	public static final double SCROLL_TAU_MS = 50;

	/** The share of the remaining distance to cover in dtMs. tau <= 0 = at once. */
	public static double rate(double dtMs, double tauMs) {
		if (tauMs <= 0) {
			return 1;
		}
		return dtMs <= 0 ? 0 : 1 - Math.exp(-dtMs / tauMs);
	}

	/** One frame of `value` easing to `target`. */
	public static double toward(double value, double target, double dtMs, double tauMs) {
		return value + (target - value) * rate(dtMs, tauMs);
	}

	/** One frame of a list's scroll. */
	public static double scroll(double value, double target, double dtMs) {
		return toward(value, target, dtMs, SCROLL_TAU_MS);
	}

	/**
	 * v moved to the nearest real screen pixel, given how many screen pixels one unit is (the GUI scale, times
	 * the HUD piece's own scale). A moving label steps by single screen pixels instead of whole GUI pixels
	 * (4 screen pixels at GUI scale 4), and its text stays sharp: between pixels Minecraft's font would smear.
	 */
	public static float snap(double v, double pxPerUnit) {
		return (float) (pxPerUnit > 0 ? Math.round(v * pxPerUnit) / pxPerUnit : Math.round(v));
	}
}
