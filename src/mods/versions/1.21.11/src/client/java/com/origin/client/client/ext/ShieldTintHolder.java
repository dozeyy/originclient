package com.origin.client.client.ext;

/**
 * Duck interface mixed into {@code Player} (ShieldTintPlayerMixin): when another player's shield was knocked out.
 * Kept on the entity, so it goes away with the player or the world.
 */
public interface ShieldTintHolder {
	/** The tickCount it was knocked out at + 1, 0 = it works. */
	int originclient$shieldBrokenAt();

	/** How many ticks it stays knocked out. */
	int originclient$shieldBrokenFor();

	void originclient$shieldBroken(int tickPlusOne, int ticks);
}
