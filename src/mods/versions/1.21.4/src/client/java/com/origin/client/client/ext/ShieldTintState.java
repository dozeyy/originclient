package com.origin.client.client.ext;

/**
 * Duck interface on vanilla's {@code ItemStackRenderState} (ShieldTintStateMixin): Broken Shield Tint's colour
 * for this drawn item, carried from where its holder is known to where it is drawn. ARGB, 0 = no tint.
 * Lives in {@code client.ext}, not the mixin package: a class there can't be loaded by normal code.
 */
public interface ShieldTintState {
	int originclient$shieldTint();

	void originclient$shieldTint(int argb);
}
