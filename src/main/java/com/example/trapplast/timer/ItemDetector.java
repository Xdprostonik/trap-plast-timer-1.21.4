package com.example.trapplast.timer;

import java.util.Locale;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;

import com.example.trapplast.config.ModConfig;

/**
 * Распознавание трапки/пласта по предмету в руке.
 *
 * <p>Базовые предметы: трапка — незеритовый лом ({@code minecraft:netherite_scrap}),
 * пласт — сушёная ламинария ({@code minecraft:dried_kelp}).
 *
 * <p>По умолчанию ({@code requireCustomItems = true}) обычный ванильный предмет без
 * кастомных компонентов таймер НЕ запускает: требуется наличие хотя бы одного из
 * компонентов {@link DataComponentTypes#CUSTOM_NAME} или
 * {@link DataComponentTypes#CUSTOM_MODEL_DATA} (в Yarn 1.21.4 класс именно
 * {@code DataComponentTypes}, а не {@code DataComponents} — это Mojang-название).
 *
 * <p>Если у предмета есть кастомное имя, оно имеет приоритет над базовым предметом:
 * имя вида «Трапка…»/«Пласт…» однозначно определяет тип.
 */
public final class ItemDetector {
	private ItemDetector() {
	}

	/** @return тип предмета или {@code null}, если это не трапка/пласт (или не проходит фильтр). */
	public static TimerKind detect(ItemStack stack, ModConfig config) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}

		boolean trapBase = stack.isOf(Items.NETHERITE_SCRAP);
		boolean plastBase = stack.isOf(Items.DRIED_KELP);
		if (!trapBase && !plastBase) {
			return null;
		}

		boolean hasCustomName = stack.contains(DataComponentTypes.CUSTOM_NAME);
		boolean hasCustomModelData = stack.contains(DataComponentTypes.CUSTOM_MODEL_DATA);
		boolean hasCustom = hasCustomName || hasCustomModelData;

		if (config.requireCustomItems && !hasCustom) {
			return null;
		}

		// Кастомное имя в приоритете: на серверах тип часто зашит именно в название.
		if (hasCustomName) {
			Text name = stack.get(DataComponentTypes.CUSTOM_NAME);
			if (name != null) {
				String lower = name.getString().toLowerCase(Locale.ROOT);
				if (lower.contains("трапк") || lower.contains("trap")) {
					return TimerKind.TRAP;
				}
				if (lower.contains("пласт") || lower.contains("plast")) {
					return TimerKind.PLAST;
				}
			}
		}

		return trapBase ? TimerKind.TRAP : TimerKind.PLAST;
	}
}
