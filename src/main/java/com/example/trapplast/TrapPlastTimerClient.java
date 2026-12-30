package com.example.trapplast;

import org.lwjgl.glfw.GLFW;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;

import com.example.trapplast.config.ModConfig;
import com.example.trapplast.gui.SettingsScreen;
import com.example.trapplast.render.HudRenderer;
import com.example.trapplast.render.WorldPlateRenderer;
import com.example.trapplast.timer.ItemDetector;
import com.example.trapplast.timer.TimerKind;
import com.example.trapplast.timer.TimerManager;

/**
 * Клиентская точка входа (Fabric client entrypoint).
 *
 * <p>Клавиши:
 * <ul>
 *   <li>{@code \} (GLFW_KEY_BACKSLASH) — открыть/закрыть меню настроек;</li>
 *   <li>{@code Ъ} (GLFW_KEY_RIGHT_BRACKET) — мгновенно вкл/выкл весь мод + уведомление в actionbar.</li>
 * </ul>
 */
public final class TrapPlastTimerClient implements ClientModInitializer {
	private static KeyBinding openMenuKey;
	private static KeyBinding toggleModKey;

	@Override
	public void onInitializeClient() {
		ModConfig.load();

		// --- Клавиши ---
		openMenuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.trap-plast-timer.open_settings", InputUtil.Type.KEYSYM,
				GLFW.GLFW_KEY_BACKSLASH, "key.category.trap-plast-timer"));
		toggleModKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.trap-plast-timer.toggle_mod", InputUtil.Type.KEYSYM,
				GLFW.GLFW_KEY_RIGHT_BRACKET, "key.category.trap-plast-timer"));

		// --- Тик: клавиши + поллинг взмахов чужих игроков + чистка ---
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openMenuKey.wasPressed()) {
				if (client.currentScreen instanceof SettingsScreen) {
					client.setScreen(null);
				} else if (client.currentScreen == null) {
					client.setScreen(new SettingsScreen());
				}
			}
			while (toggleModKey.wasPressed()) {
				if (client.currentScreen != null && !(client.currentScreen instanceof SettingsScreen)) {
					continue;
				}
				ModConfig config = ModConfig.get();
				config.enabled = !config.enabled;
				config.save();
				if (client.player != null) {
					client.player.sendMessage(
							Text.literal("Trap & Plast Timer: ")
									.append(Text.literal(config.enabled ? "ВКЛ" : "ВЫКЛ")
											.formatted(config.enabled ? Formatting.GREEN : Formatting.RED)),
							true);
				}
				if (!config.enabled) {
					TimerManager.INSTANCE.clearAll();
				}
			}
			TimerManager.INSTANCE.onClientTick(client);
		});

		// --- Свои активации: использование предмета локальным игроком ---
		UseItemCallback.EVENT.register((player, world, hand) -> {
			// В синглплеере колбэк стреляет и на сервере — нужен именно клиентский мир
			// и именно локальный игрок.
			if (!world.isClient
					|| player != MinecraftClient.getInstance().player) {
				return ActionResult.PASS;
			}
			ItemStack stack = player.getStackInHand(hand);
			TimerKind kind = ItemDetector.detect(stack, ModConfig.get());
			if (kind != null) {
				TimerManager.INSTANCE.onOwnUse(kind, player);
			}
			return ActionResult.PASS;
		});

		// --- Рендер ---
		WorldPlateRenderer.register();
		HudRenderer.register();

		TrapPlastTimer.LOGGER.info("Trap & Plast Timer загружен (меню — клавиша \\)");
	}
}
