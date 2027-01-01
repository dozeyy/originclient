package com.origin.client.client.mixin;

import com.origin.client.client.mods.ShieldTint;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, other players. 1.20.2 Player (bytecode-verified):
//   public void handleEntityEvent(byte)  -- the client side of Level.broadcastEntityEvent; Player.disableShield
//   sends 30 for the player whose shield an axe knocked out.
// If it stops applying: only your own shield is tinted.
@Mixin(Player.class)
public class ShieldTintPlayerMixin implements ShieldTint.Holder {
	@Unique
	private int originclient$shieldBrokenAt;

	@Inject(method = "handleEntityEvent", at = @At("HEAD"))
	private void originclient$shieldDisabled(byte event, CallbackInfo ci) {
		try {
			ShieldTint.onEntityEvent((Player) (Object) this, event);
		} catch (Throwable t) {
			ShieldTint.fail("shield break event", t);
		}
	}

	@Override
	public int originclient$shieldBrokenAt() {
		return originclient$shieldBrokenAt;
	}

	@Override
	public void originclient$shieldBrokenAt(int tickPlusOne) {
		originclient$shieldBrokenAt = tickPlusOne;
	}
}
