package com.origin.client.client.mixin;

import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, other players. 26.1 to 26.3 ClientPacketListener (bytecode-verified):
//   public void handleSoundEvent(ClientboundSoundPacket)
//     PacketUtils.ensureRunningOnSameThread (on the network thread this throws, so TAIL is only ever reached on the
//     game's own thread), then level.playSeededSound, then the one return.
// If it stops applying: only your own shield is tinted.
@Mixin(ClientPacketListener.class)
public class ShieldTintSoundMixin {
	@Inject(method = "handleSoundEvent", at = @At("TAIL"))
	private void originclient$shieldDisabled(ClientboundSoundPacket packet, CallbackInfo ci) {
		try {
			ShieldTint.onSound(packet);
		} catch (Throwable t) {
			ShieldTint.fail("shield break sound", t);
		}
	}
}
