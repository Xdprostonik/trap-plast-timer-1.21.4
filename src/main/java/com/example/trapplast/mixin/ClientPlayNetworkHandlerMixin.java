package com.example.trapplast.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.EntityAnimationS2CPacket;
import net.minecraft.util.Hand;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.trapplast.timer.TimerManager;

/**
 * Отслеживание вражеских активаций по пакету {@link EntityAnimationS2CPacket}:
 * сервер рассылает его, когда другой игрок взмахивает рукой.
 * Здесь проверяем, что в поднимаемой руке трапка/пласт, и заводим таймер.
 *
 * <p>Это основной путь; поллинг {@code handSwinging} в тике — подстраховка.
 * Дубль одного взмаха склеивает дедупликация в {@link TimerManager#onEnemySwing}.
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {

	@Inject(method = "onEntityAnimation", at = @At("HEAD"))
	private void trapPlastTimer$onEntityAnimation(EntityAnimationS2CPacket packet, CallbackInfo ci) {
		int animationId = packet.getAnimationId();
		if (animationId != EntityAnimationS2CPacket.SWING_MAIN_HAND
				&& animationId != EntityAnimationS2CPacket.SWING_OFF_HAND) {
			return;
		}

		MinecraftClient client = MinecraftClient.getInstance();
		if (client.world == null || client.player == null) {
			return;
		}

		Entity entity = client.world.getEntityById(packet.getEntityId());
		if (!(entity instanceof AbstractClientPlayerEntity player)) {
			return;
		}
		if (player == client.player) {
			return;
		}

		Hand hand = animationId == EntityAnimationS2CPacket.SWING_MAIN_HAND
				? Hand.MAIN_HAND
				: Hand.OFF_HAND;
		TimerManager.INSTANCE.onEnemySwing(player, hand, client.world);
	}
}
