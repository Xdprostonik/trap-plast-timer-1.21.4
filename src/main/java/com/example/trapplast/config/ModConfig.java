package com.example.trapplast.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.fabricmc.loader.api.FabricLoader;

import com.example.trapplast.TrapPlastTimer;

/**
 * Конфигурация мода. Сохраняется в {@code config/trap-plast-timer.json}
 * (Gson доступен в рантайме Minecraft/Fabric Loader, отдельная зависимость не нужна).
 */
public final class ModConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private static ModConfig instance = new ModConfig();

	// --- Тумблеры ---
	/** Главный тумблер всего мода. */
	public boolean enabled = true;
	/** Отслеживать трапки. */
	public boolean trapEnabled = true;
	/** Отслеживать пласты. */
	public boolean plastEnabled = true;
	/** Свой таймер белым текстом чуть выше хотбара. */
	public boolean ownTimerEnabled = true;
	/** Вражеские 3D billboard-плашки в мире. */
	public boolean enemyPlatesEnabled = true;
	/** Мини-список вражеских таймеров, когда игрок отвернулся. */
	public boolean miniListEnabled = true;
	/** Полоска прогресса под плашкой + смена цвета текста/полоски (жёлтый < 5 c, красный < 3 c). */
	public boolean progressBarAndColor = true;
	/**
	 * Детект вражеских активаций по уменьшению стака в руке и по появившимся блокам.
	 * Нужен для серверов, которые не шлют взмах руки, а просто списывают предмет.
	 */
	public boolean stackDecreaseDetection = true;
	/**
	 * Требовать кастомные компоненты предмета (CUSTOM_NAME / CUSTOM_MODEL_DATA).
	 * Когда включено (по умолчанию), обычный ванильный лом/ламинария таймер не запускают.
	 */
	public boolean requireCustomItems = true;

	// --- Ползунки ---
	/** Масштаб 3D-плашки, 0.5 .. 2.0. */
	public double plateScale = 1.0;
	/** Прозрачность чёрного фона плашки, 0.0 .. 1.0 (альфа чёрного прямоугольника в рендере). */
	public double plateBackgroundAlpha = 0.75;
	/** Прозрачность текста плашки (и заливки полоски прогресса), 0.05 .. 1.0. */
	public double plateTextAlpha = 1.0;
	/** Смещение по Y текста своего таймера над хотбаром, -30 .. 80. */
	public int ownTimerYOffset = 0;
	/** Мини-список: отступ от правого края экрана. */
	public int miniListOffsetX = 8;
	/** Мини-список: отступ сверху экрана. */
	public int miniListOffsetY = 8;

	// --- Длительности (секунды) ---
	public double trapDurationSeconds = 15.0;
	public double plastDurationSeconds = 20.0;

	public ModConfig() {
	}

	public static ModConfig get() {
		return instance;
	}

	public static Path configPath() {
		return FabricLoader.getInstance().getConfigDir().resolve(TrapPlastTimer.MOD_ID + ".json");
	}

	/** Загружает конфиг с диска (если файла нет или он битый — остаются значения по умолчанию). */
	public static ModConfig load() {
		Path path = configPath();
		if (Files.exists(path)) {
			try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
				ModConfig loaded = GSON.fromJson(reader, ModConfig.class);
				if (loaded != null) {
					instance = loaded;
				}
			} catch (Exception e) {
				TrapPlastTimer.LOGGER.warn("Не удалось прочитать {}, используются значения по умолчанию", path, e);
			}
		}
		instance.normalize();
		return instance;
	}

	public synchronized void save() {
		normalize();
		Path path = configPath();
		try {
			if (path.getParent() != null) {
				Files.createDirectories(path.getParent());
			}
			try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
				GSON.toJson(this, writer);
			}
		} catch (IOException e) {
			TrapPlastTimer.LOGGER.warn("Не удалось сохранить конфиг {}", path, e);
		}
	}

	/** Ограничивает числовые поля допустимыми диапазонами (страховка от ручной правки JSON). */
	public void normalize() {
		plateScale = clamp(plateScale, 0.5, 2.0);
		plateBackgroundAlpha = clamp(plateBackgroundAlpha, 0.0, 1.0);
		plateTextAlpha = clamp(plateTextAlpha, 0.05, 1.0);
		ownTimerYOffset = (int) clamp(ownTimerYOffset, -30, 80);
		miniListOffsetX = (int) clamp(miniListOffsetX, 0, 600);
		miniListOffsetY = (int) clamp(miniListOffsetY, 0, 600);
		trapDurationSeconds = clamp(trapDurationSeconds, 1.0, 120.0);
		plastDurationSeconds = clamp(plastDurationSeconds, 1.0, 120.0);
	}

	private static double clamp(double value, double min, double max) {
		if (Double.isNaN(value)) {
			return min;
		}
		return Math.max(min, Math.min(max, value));
	}

	public boolean isKindEnabled(com.example.trapplast.timer.TimerKind kind) {
		return switch (kind) {
			case TRAP -> trapEnabled;
			case PLAST -> plastEnabled;
		};
	}
}
