package com.origin.client.client.ext;

/**
 * Duck interface mixed into vanilla's {@code ItemStackRenderState} (ShieldTintStateMixin): the Broken Shield Tint
 * colour goes with the held item from where it is prepared (the holder is known) to where it is drawn (it isn't).
 * Here and not in the mixin package for the reason given in {@link ItemScaleState}.
 */
public interface ShieldTintState {
	/** ARGB, 0 = no tint. */
	int originclient$shieldTint();

	void originclient$shieldTint(int argb);
}
