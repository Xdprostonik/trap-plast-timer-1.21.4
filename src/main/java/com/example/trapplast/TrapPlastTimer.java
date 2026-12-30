package com.example.trapplast;

import net.minecraft.util.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Trap &amp; Plast Timer — клиентский мод для Minecraft 1.21.4 (Fabric, Yarn).
 * Точка входа — {@link TrapPlastTimerClient} (client entrypoint в fabric.mod.json).
 */
public final class TrapPlastTimer {
	public static final String MOD_ID = "trap-plast-timer";

	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private TrapPlastTimer() {
	}

	public static Identifier id(String path) {
		return Identifier.of(MOD_ID, path);
	}
}
