package com.origin.client.client.mixin;

import com.origin.client.client.mods.ShieldTint;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Broken Shield Tint, other players. 1.21.6-1.21.8 ClientPacketListener (bytecode-verified):
//   public void handleSoundEvent(ClientboundSoundPacket)
//     PacketUtils.ensureRunningOnSameThread (throws on the network thread, then it runs again on the game thread);
//     level.playSeededSound(...); return.
// TAIL, so only the game thread's run gets here.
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
