package com.example.trapplast.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.Vec3d;

import com.example.trapplast.config.ModConfig;
import com.example.trapplast.timer.ActiveTimer;
import com.example.trapplast.timer.TimerKind;
import com.example.trapplast.timer.TimerManager;

/**
 * 2D HUD (HudRenderCallback):
 * <ul>
 *   <li>свои таймеры — чистый белый текст прямо над хотбаром (без фона, с тенью);</li>
 *   <li>мини-список вражеских таймеров, которые сейчас вне поля зрения камеры
 *       (игрок отвернулся) — компактно в углу экрана, позиция настраивается;</li>
 *   <li>карточка под прицелом — когда игрок смотрит на активную вражескую
 *       трапку/пласт (конус взгляда ~20°): таймер читается даже вплотную к стене,
 *       без отключения depth test в 3D.</li>
 * </ul>
 */
public final class HudRenderer {
	/** Максимум строк мини-списка на экране. */
	private static final int MAX_MINI_LIST_ENTRIES = 6;
	/** Косинус угла ~69°: ниже этого таймер считается «вне поля зрения». */
	private static final double IN_VIEW_DOT = 0.35;
	/** Косинус ~20°: прицел пользователя смотрит на постройку (карточка под прицелом). */
	private static final double CROSSHAIR_DOT = 0.9397;
	/** Дальше этого расстояния карточка под прицелом не показывается. */
	private static final double CROSSHAIR_MAX_DISTANCE = 32.0;

	private HudRenderer() {
	}

	public static void register() {
		HudRenderCallback.EVENT.register(
				(drawContext, tickCounter) -> {
					ModConfig config = ModConfig.get();
					if (!config.enabled) {
						return;
					}
					MinecraftClient client = MinecraftClient.getInstance();
					if (client.player == null || client.world == null || client.currentScreen != null) {
						return;
					}

					long now = System.currentTimeMillis();
					if (config.ownTimerEnabled) {
						renderOwnTimers(drawContext, client, now);
					}
					if (config.miniListEnabled) {
						renderMiniList(drawContext, client, config, now);
					}
					if (config.enemyPlatesEnabled) {
						renderCrosshairCard(drawContext, client, config, now);
					}
				});
	}

	/** Свои таймеры: белый текст над полосой опыта/здоровья, без чёрного фона. */
	private static void renderOwnTimers(DrawContext drawContext, MinecraftClient client, long now) {
		List<ActiveTimer> own = TimerManager.INSTANCE.getOwnTimers(now);
		if (own.isEmpty()) {
			return;
		}
		ModConfig config = ModConfig.get();
		int scaledWidth = drawContext.getScaledWindowWidth();
		int scaledHeight = drawContext.getScaledWindowHeight();
		int lineHeight = client.textRenderer.fontHeight + 1;
		// Низняя строка — чуть выше полосы здоровья/опыта (хотбар внизу экрана).
		int bottomLineY = scaledHeight - 54 - config.ownTimerYOffset;

		for (int i = 0; i < own.size(); i++) {
			ActiveTimer timer = own.get(i);
			String text = timer.kind.label + ": "
					+ String.format(Locale.ROOT, "%.1f", timer.remainingSeconds(now)) + "s";
			int y = bottomLineY - (own.size() - 1 - i) * lineHeight;
			int x = (scaledWidth - client.textRenderer.getWidth(text)) / 2;
			// Чистый белый, стандартная тень шрифта — без подложки.
			drawContext.drawTextWithShadow(client.textRenderer, text, x, y, TimerColors.WHITE);
		}
	}

	/**
	 * Мини-список вражеских таймеров, не попадающих в поле зрения камеры.
	 * Сортировка — по остатку времени (сначала те, что скоро исчезнут), сверху вниз.
	 */
	private static void renderMiniList(DrawContext drawContext, MinecraftClient client,
			ModConfig config, long now) {
		List<ActiveTimer> enemies = TimerManager.INSTANCE.getEnemyTimers(now);
		if (enemies.isEmpty()) {
			return;
		}

		Vec3d camPos = client.gameRenderer.getCamera().getPos();
		Vec3d look = client.player.getRotationVec(1.0f);
		List<ActiveTimer> offScreen = new ArrayList<>();
		for (ActiveTimer timer : enemies) {
			if (timer.pos == null) {
				continue;
			}
			if (!isInView(camPos, look, timer.pos)) {
				offScreen.add(timer);
			}
		}
		if (offScreen.isEmpty()) {
			return;
		}

		offScreen.sort(Comparator.comparingDouble(t -> t.remainingSeconds(now)));
		if (offScreen.size() > MAX_MINI_LIST_ENTRIES) {
			offScreen = offScreen.subList(0, MAX_MINI_LIST_ENTRIES);
		}

		Vec3d playerPos = client.player.getPos();
		List<String> lines = new ArrayList<>(offScreen.size());
		int maxWidth = 0;
		for (ActiveTimer timer : offScreen) {
			double remaining = timer.remainingSeconds(now);
			int distance = (int) Math.round(playerPos.distanceTo(timer.pos));
			String line = timer.kind.label + ": "
					+ String.format(Locale.ROOT, "%.1f", remaining) + "s · " + distance + "м";
			lines.add(line);
			maxWidth = Math.max(maxWidth, client.textRenderer.getWidth(line));
		}

		int lineHeight = client.textRenderer.fontHeight + 1;
		int rightEdge = drawContext.getScaledWindowWidth() - config.miniListOffsetX;
		int top = config.miniListOffsetY;
		int left = rightEdge - maxWidth - 8;

		// Компактная полупрозрачная подложка для читаемости.
		drawContext.fill(left, top - 2, rightEdge + 2, top + lines.size() * lineHeight + 1, 0x70000000);

		for (int i = 0; i < lines.size(); i++) {
			ActiveTimer timer = offScreen.get(i);
			int color = TimerColors.thresholdColor(timer.remainingSeconds(now), config.progressBarAndColor);
			int width = client.textRenderer.getWidth(lines.get(i));
			drawContext.drawTextWithShadow(client.textRenderer, lines.get(i),
					rightEdge - width, top + i * lineHeight, color);
		}
	}

	/**
	 * Компактная карточка с таймером прямо под прицелом: когда конус взгляда игрока
	 * (~20°) направлен на активную вражескую трапку/пласт. Работает вплотную к стене
	 * и без отключения depth test — это просто 2D HUD поверх уже отрисованного мира.
	 */
	private static void renderCrosshairCard(DrawContext drawContext, MinecraftClient client,
			ModConfig config, long now) {
		List<ActiveTimer> enemies = TimerManager.INSTANCE.getEnemyTimers(now);
		if (enemies.isEmpty()) {
			return;
		}

		Vec3d camPos = client.gameRenderer.getCamera().getPos();
		Vec3d look = client.player.getRotationVec(1.0f);

		ActiveTimer best = null;
		double bestDot = CROSSHAIR_DOT;
		for (ActiveTimer timer : enemies) {
			if (timer.pos == null) {
				continue;
			}
			// Цель для конуса — тело постройки: у трапки якорь плашки поднят над крышей,
			// поэтому смотрим на точку ниже неё, ближе к центру коробки.
			double targetY = timer.pos.y - (timer.kind == TimerKind.TRAP ? 1.5 : 0.0);
			Vec3d toTarget = new Vec3d(timer.pos.x - camPos.x, targetY - camPos.y, timer.pos.z - camPos.z);
			double lengthSq = toTarget.lengthSquared();
			if (lengthSq < 1.0E-6 || lengthSq > CROSSHAIR_MAX_DISTANCE * CROSSHAIR_MAX_DISTANCE) {
				continue;
			}
			double dot = (toTarget.x * look.x + toTarget.y * look.y + toTarget.z * look.z)
					/ Math.sqrt(lengthSq);
			if (dot > bestDot) {
				bestDot = dot;
				best = timer;
			}
		}
		if (best == null) {
			return;
		}

		double remaining = best.remainingSeconds(now);
		String text = best.kind.label + ": " + String.format(Locale.ROOT, "%.1f", remaining) + "s";
		int textWidth = client.textRenderer.getWidth(text);
		int textHeight = client.textRenderer.fontHeight;

		int centerX = drawContext.getScaledWindowWidth() / 2;
		int centerY = drawContext.getScaledWindowHeight() / 2;
		int padX = 5;
		int padY = 3;
		int cardLeft = centerX - textWidth / 2 - padX;
		int cardTop = centerY + 14;
		int cardRight = centerX + textWidth / 2 + padX;
		int cardBottom = cardTop + textHeight + padY * 2;

		// Фон карточки — с той же прозрачностью, что и подложка 3D-плашки.
		int bgAlpha = Math.round((float) config.plateBackgroundAlpha * 255.0f);
		drawContext.fill(cardLeft, cardTop, cardRight, cardBottom, (bgAlpha << 24) | 0x000000);

		int rgb = TimerColors.thresholdColor(remaining, config.progressBarAndColor);
		int textAlphaByte = Math.round((float) config.plateTextAlpha * 255.0f);
		int argb = (textAlphaByte << 24) | (rgb & 0xFFFFFF);
		drawContext.drawTextWithShadow(client.textRenderer, text,
				centerX - textWidth / 2, cardTop + padY, argb);
	}

	/** Попадает ли точка в конус взгляда игрока (приблизительно по направлению камеры игрока). */
	private static boolean isInView(Vec3d camPos, Vec3d look, Vec3d target) {
		Vec3d toTarget = new Vec3d(target.x - camPos.x, target.y - camPos.y, target.z - camPos.z);
		double lengthSq = toTarget.lengthSquared();
		if (lengthSq < 1.0E-6) {
			return true;
		}
		double length = Math.sqrt(lengthSq);
		double dot = (toTarget.x * look.x + toTarget.y * look.y + toTarget.z * look.z) / length;
		return dot > IN_VIEW_DOT;
	}
}
