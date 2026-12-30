package com.example.trapplast.timer;

import com.example.trapplast.config.ModConfig;

/** Вид отслеживаемой постройки: трапка или пласт. */
public enum TimerKind {
	TRAP("Трапка"),
	PLAST("Пласт");

	public final String label;

	TimerKind(String label) {
		this.label = label;
	}

	/** Длительность в секундах из актуального конфига (можно менять в GUI). */
	public double durationSeconds(ModConfig config) {
		return switch (this) {
			case TRAP -> config.trapDurationSeconds;
			case PLAST -> config.plastDurationSeconds;
		};
	}
}
