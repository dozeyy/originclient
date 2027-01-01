package com.origin.client.client.mixin;

import com.origin.client.client.ext.ShieldTintHolder;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Broken Shield Tint, other players: remembers on the player when their shield was knocked out (ShieldTint.onSound).
// If it stops applying: only your own shield is tinted.
@Mixin(Player.class)
public class ShieldTintPlayerMixin implements ShieldTintHolder {
	@Unique
	private int originclient$shieldBrokenAt;
	@Unique
	private int originclient$shieldBrokenFor;

	@Override
	public int originclient$shieldBrokenAt() {
		return originclient$shieldBrokenAt;
	}

	@Override
	public int originclient$shieldBrokenFor() {
		return originclient$shieldBrokenFor;
	}

	@Override
	public void originclient$shieldBroken(int tickPlusOne, int ticks) {
		originclient$shieldBrokenAt = tickPlusOne;
		originclient$shieldBrokenFor = ticks;
	}
}
