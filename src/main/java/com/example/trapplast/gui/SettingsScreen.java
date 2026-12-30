package com.example.trapplast.gui;

import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import com.example.trapplast.config.ModConfig;

/**
 * Кастомное окно настроек мода (клавиша «\»).
 * Слева — тумблеры кнопками, справа — ползунки. Каждое изменение сразу пишется в JSON-конфиг.
 */
public class SettingsScreen extends Screen {
	public SettingsScreen() {
		super(Text.literal("Trap & Plast Timer"));
	}

	@Override
	protected void init() {
		ModConfig config = ModConfig.get();

		int margin = 8;
		int gap = 8;
		int available = Math.max(120, this.width - margin * 2);
		int columnWidth = Math.min(190, (available - gap) / 2);
		int totalWidth = columnWidth * 2 + gap;
		int leftX = (this.width - totalWidth) / 2;
		int rightX = leftX + columnWidth + gap;

		// На маленьких окнах ряды чуть плотнее, чтобы всё помещалось.
		int rowStep = this.height < 300 ? 21 : 23;
		int leftY = 40;
		int rightY = 40;

		// --- Левая колонка: тумблеры ---
		addToggle(leftX, leftY, columnWidth, "Мод", () -> config.enabled, v -> config.enabled = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Трапка", () -> config.trapEnabled, v -> config.trapEnabled = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Пласт", () -> config.plastEnabled, v -> config.plastEnabled = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Свой таймер над хотбаром", () -> config.ownTimerEnabled,
				v -> config.ownTimerEnabled = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Вражеские 3D-плашки", () -> config.enemyPlatesEnabled,
				v -> config.enemyPlatesEnabled = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Мини-список при отвороте", () -> config.miniListEnabled,
				v -> config.miniListEnabled = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Полоска прогресса и цвет", () -> config.progressBarAndColor,
				v -> config.progressBarAndColor = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Только кастомные предметы", () -> config.requireCustomItems,
				v -> config.requireCustomItems = v);
		leftY += rowStep;
		addToggle(leftX, leftY, columnWidth, "Детект по уменьшению стака в руке", () -> config.stackDecreaseDetection,
				v -> config.stackDecreaseDetection = v);

		// --- Правая колонка: ползунки ---
		addSlider(rightX, rightY, columnWidth, "Масштаб плашки",
				0.5, 2.0, 0.05, config.plateScale,
				v -> config.plateScale = v,
				v -> String.format(Locale.ROOT, "Масштаб плашки: %.2fx", v));
		rightY += rowStep;
		addSlider(rightX, rightY, columnWidth, "Прозрачность фона плашки",
				0.0, 1.0, 0.01, config.plateBackgroundAlpha,
				v -> config.plateBackgroundAlpha = v,
				v -> String.format(Locale.ROOT, "Фон плашки: %.0f%%", v * 100.0));
		rightY += rowStep;
		addSlider(rightX, rightY, columnWidth, "Прозрачность текста плашки",
				0.05, 1.0, 0.01, config.plateTextAlpha,
				v -> config.plateTextAlpha = v,
				v -> String.format(Locale.ROOT, "Текст плашки: %.0f%%", v * 100.0));
		rightY += rowStep;
		addSlider(rightX, rightY, columnWidth, "Свой таймер: смещение Y",
				-30.0, 80.0, 1.0, config.ownTimerYOffset,
				v -> config.ownTimerYOffset = (int) Math.round(v),
				v -> String.format(Locale.ROOT, "Свой таймер Y: %+d", (int) Math.round(v)));
		rightY += rowStep;
		addSlider(rightX, rightY, columnWidth, "Время трапки",
				5.0, 60.0, 0.5, config.trapDurationSeconds,
				v -> config.trapDurationSeconds = v,
				v -> String.format(Locale.ROOT, "Трапка: %.1f c", v));
		rightY += rowStep;
		addSlider(rightX, rightY, columnWidth, "Время пласта",
				5.0, 60.0, 0.5, config.plastDurationSeconds,
				v -> config.plastDurationSeconds = v,
				v -> String.format(Locale.ROOT, "Пласт: %.1f c", v));
		rightY += rowStep;
		addSlider(rightX, rightY, columnWidth, "Мини-список: отступ справа",
				0.0, 300.0, 2.0, config.miniListOffsetX,
				v -> config.miniListOffsetX = (int) Math.round(v),
				v -> String.format(Locale.ROOT, "Мини-список ←→: %d", (int) Math.round(v)));
		rightY += rowStep;
		addSlider(rightX, rightY, columnWidth, "Мини-список: отступ сверху",
				0.0, 300.0, 2.0, config.miniListOffsetY,
				v -> config.miniListOffsetY = (int) Math.round(v),
				v -> String.format(Locale.ROOT, "Мини-список ↕: %d", (int) Math.round(v)));

		// --- Закрытие ---
		this.addDrawableChild(ButtonWidget.builder(Text.literal("Готово"),
						button -> this.close())
				.dimensions(this.width / 2 - 60, this.height - 28, 120, 20)
				.build());
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float delta) {
		this.renderBackground(context, mouseX, mouseY, delta);
		context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 12, 0xFFFFFF);
		context.drawCenteredTextWithShadow(this.textRenderer,
				Text.literal("\\ — открыть/закрыть меню · Ъ — вкл/выкл мод в бою"),
				this.width / 2, 25, 0xAAAAAA);
		super.render(context, mouseX, mouseY, delta);
	}

	@Override
	public void removed() {
		ModConfig.get().save();
		super.removed();
	}

	@Override
	public boolean shouldPause() {
		return false;
	}

	// ------------------------------------------------------------------ helpers

	private void addToggle(int x, int y, int width, String name, BooleanSupplier getter, Consumer<Boolean> setter) {
		ButtonWidget button = ButtonWidget.builder(toggleText(name, getter.getAsBoolean()), pressed -> {
					boolean newValue = !getter.getAsBoolean();
					setter.accept(newValue);
					pressed.setMessage(toggleText(name, newValue));
					ModConfig.get().save();
				})
				.dimensions(x, y, width, 20)
				.build();
		this.addDrawableChild(button);
	}

	private static Text toggleText(String name, boolean value) {
		return Text.literal(name + ": ")
				.append(Text.literal(value ? "ВКЛ" : "ВЫКЛ")
						.formatted(value ? Formatting.GREEN : Formatting.RED));
	}

	private void addSlider(int x, int y, int width, String name, double min, double max, double step,
			double current, DoubleConsumer setter, DoubleFunction<String> formatter) {
		double normalized = (current - min) / (max - min);
		SliderWidget slider = new SliderWidget(x, y, width, 20,
				Text.literal(formatter.apply(current)), normalized) {
			@Override
			protected void updateMessage() {
				this.setMessage(Text.literal(formatter.apply(snappedValue())));
			}

			@Override
			protected void applyValue() {
				setter.accept(snappedValue());
				ModConfig.get().save();
			}

			private double snappedValue() {
				double raw = min + this.value * (max - min);
				double snapped = Math.round(raw / step) * step;
				return Math.max(min, Math.min(max, snapped));
			}
		};
		this.addDrawableChild(slider);
	}
}
