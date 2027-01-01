package com.origin.client.client.mixin;

import com.origin.client.client.mods.ShieldTint;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Broken Shield Tint, other players: how long this player's shield is out, set by ShieldTint.onSound.
// If it stops applying: only your own shield is tinted.
@Mixin(Player.class)
public class ShieldTintPlayerMixin implements ShieldTint.Holder {
	@Unique
	private int originclient$shieldFrom, originclient$shieldUntil;

	@Override
	public int originclient$shieldBrokenFrom() {
		return originclient$shieldFrom;
	}

	@Override
	public int originclient$shieldBrokenUntil() {
		return originclient$shieldUntil;
	}

	@Override
	public void originclient$shieldBroken(int from, int until) {
		originclient$shieldFrom = from;
		originclient$shieldUntil = until;
	}
}
