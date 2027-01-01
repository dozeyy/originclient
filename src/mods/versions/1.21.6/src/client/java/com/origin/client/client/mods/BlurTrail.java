package com.origin.client.client.mods;

/**
 * Motion Blur's maths (pure Java, tested by tools/motion-tests): how much of the last frame this
 * frame keeps, so a trail lasts the same time at any frame rate. 1.21.1's curve, fed by the real
 * frame time; the baked chains (motion_blur_1..10.json) hold its value at 60 fps.
 */
public final class BlurTrail {
	/** A pause or a hitch counts as at most this long (1.21.1's clamp), so the blur never jumps to nothing. */
	public static final double MAX_SECONDS = 0.1;

	private BlurTrail() {
	}

	/** Seconds since the last drawn frame; 0 for lastNanos = the first frame, taken as 60 fps. */
	public static double seconds(long lastNanos, long nowNanos) {
		if (lastNanos == 0L) {
			return 1.0 / 60.0;
		}
		return Math.max(0.0, Math.min(MAX_SECONDS, (nowNanos - lastNanos) / 1.0e9));
	}

	/**
	 * The share of the last frame kept: exp(-dt / tau), tau = amount / 10 * 0.2 s. No upper cap:
	 * 1.21.1's (0.97, and no frame shorter than 1/480 s) shortens the trail at high frame rates.
	 * The shader's smallest step is what keeps a long trail from sticking.
	 */
	public static float blend(double seconds, double amount) {
		if (amount <= 0.0) {
			return 0f;
		}
		return (float) Math.exp(-seconds / (amount / 10.0 * 0.2));
	}
}
