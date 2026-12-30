package com.example.trapplast.timer;

import java.util.UUID;

import net.minecraft.util.math.Vec3d;

import org.jetbrains.annotations.Nullable;

/**
 * Один активный таймер трапки/пласта.
 * Для своих построек {@link #pos} == null и {@link #own} == true (3D-плашка не рисуется).
 */
public final class ActiveTimer {
	public final TimerKind kind;
	public final boolean own;
	@Nullable
	public final UUID ownerUuid;
	public final String ownerName;
	/** Геометрический центр постройки в мире (для вражеских плашек); null для своих. */
	@Nullable
	public final Vec3d pos;
	public final long startMillis;
	/** Снапшот длительности в момент активации (потом можно крутить ползунок — уже идущие не сдвинутся). */
	public final double durationSeconds;

	public ActiveTimer(TimerKind kind, boolean own, @Nullable UUID ownerUuid, String ownerName,
			@Nullable Vec3d pos, long startMillis, double durationSeconds) {
		this.kind = kind;
		this.own = own;
		this.ownerUuid = ownerUuid;
		this.ownerName = ownerName;
		this.pos = pos;
		this.startMillis = startMillis;
		this.durationSeconds = durationSeconds;
	}

	public double remainingSeconds(long nowMillis) {
		double elapsed = (nowMillis - startMillis) / 1000.0;
		return durationSeconds - elapsed;
	}

	public boolean isExpired(long nowMillis) {
		return remainingSeconds(nowMillis) <= 0.0;
	}

	/** Доля оставшегося времени 0..1 (для полоски прогресса). */
	public double fractionRemaining(long nowMillis) {
		if (durationSeconds <= 0.0) {
			return 0.0;
		}
		double fraction = remainingSeconds(nowMillis) / durationSeconds;
		return Math.max(0.0, Math.min(1.0, fraction));
	}
}
