package com.example.trapplast.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.mojang.blaze3d.systems.RenderSystem;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.font.TextRenderer.TextLayerType;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;

import org.joml.Matrix4f;

import com.example.trapplast.config.ModConfig;
import com.example.trapplast.timer.ActiveTimer;
import com.example.trapplast.timer.TimerManager;

/**
 * Вражеские 3D billboard-плашки в мире (WorldRenderEvents.LAST — самый поздний
 * этап мирового рендера: непрозрачные и полупрозрачные слои уже в фреймбуфере,
 * depth buffer цел, плашку не перекрывают ни частицы, ни прозрачная террейна;
 * текст при этом — через Immediate-буферы с явным flush).
 *
 * <p>Плашка всегда повёрнута лицом к камере (умножаем на кватернион камеры,
 * как ванильный рендер никнеймов), размер — в «текстовых» единицах с масштабом
 * 0.025 &times; настройка, подложка и полоска прогресса рисуются квадами
 * POSITION_COLOR через Tessellator/BufferBuilder, текст — через
 * {@link TextRenderer#draw} слоем {@link TextLayerType#NORMAL}.
 *
 * <p>Depth test ВКЛЮЧЁН и у квадов (RenderSystem.enableDepthTest()), и у текстового
 * слоя NORMAL: плашки не просвечивают сквозь стены.
 */
public final class WorldPlateRenderer {
	/** Базовый масштаб текста как у ванильных неймплаates (0.025), дальше — конфиг. */
	private static final float BASE_TEXT_SCALE = 0.025f;
	/** Плашки дальше этого расстояния не рендерятся. */
	private static final double MAX_RENDER_DISTANCE_SQUARED = 64.0 * 64.0;

	private WorldPlateRenderer() {
	}

	public static void register() {
		WorldRenderEvents.LAST.register(context -> {
			ModConfig config = ModConfig.get();
			if (!config.enabled || !config.enemyPlatesEnabled) {
				return;
			}
			MinecraftClient client = MinecraftClient.getInstance();
			if (client.textRenderer == null) {
				return;
			}
			// В LAST буферизованных consumers у контекста уже нет — берём Immediate
			// напрямую у BufferBuilderStorage и флашим его сами после текста.
			VertexConsumerProvider.Immediate immediate = client.getBufferBuilders().getEntityVertexConsumers();
			// Свой стек с гарантированным identity-базисом, не зависящий от состояния
			// стека рендерера мира в этой точке кадра.
			MatrixStack matrices = new MatrixStack();

			long now = System.currentTimeMillis();
			List<ActiveTimer> timers = TimerManager.INSTANCE.getEnemyTimers(now);
			if (timers.isEmpty()) {
				return;
			}

			Camera camera = context.camera();
			Vec3d camPos = camera.getPos();

			// Сначала отсекаем далёкие/беспозиционные таймеры, чтобы не открывать пустой буфер.
			List<ActiveTimer> visible = new ArrayList<>(timers.size());
			for (ActiveTimer timer : timers) {
				if (timer.pos != null && timer.pos.squaredDistanceTo(camPos) <= MAX_RENDER_DISTANCE_SQUARED) {
					visible.add(timer);
				}
			}
			if (visible.isEmpty()) {
				return;
			}

			float scale = BASE_TEXT_SCALE * (float) config.plateScale;
			boolean showBar = config.progressBarAndColor;
			// Альфа чёрного прямоугольника плашки — напрямую из ползунка «Фон плашки»
			// (в квадах POSITION_COLOR это четвёртый float-канал color(r,g,b,a)).
			float alpha = (float) config.plateBackgroundAlpha;
			// Альфа текста и заливки полоски — ползунок «Текст плашки» (ARGB в TextRenderer.draw).
			float textAlpha = (float) config.plateTextAlpha;
			int textAlphaByte = Math.round(textAlpha * 255.0f);

			// Все квады подложек/полосок всех плашек собираем в один BufferBuilder.
			BufferBuilder buffer = Tessellator.getInstance()
					.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);

			for (ActiveTimer timer : visible) {
				double remaining = timer.remainingSeconds(now);
				String text = timer.kind.label + ": "
						+ String.format(Locale.ROOT, "%.1f", remaining) + "s";
				int textColor = TimerColors.thresholdColor(remaining, showBar);

				TextRenderer textRenderer = client.textRenderer;
				int textWidth = textRenderer.getWidth(text);
				float padX = 4.0f;
				float padTop = 3.0f;
				float padBottom = 3.0f;
				float barGap = showBar ? 2.0f : 0.0f;
				float barHeight = showBar ? 3.0f : 0.0f;

				float plateHalfWidth = (textWidth + padX * 2.0f) / 2.0f;
				float plateTop = -padTop;
				float plateBottom = textRenderer.fontHeight + barGap + barHeight + padBottom;

				matrices.push();
				matrices.translate(timer.pos.x - camPos.x, timer.pos.y - camPos.y, timer.pos.z - camPos.z);
				matrices.multiply(camera.getRotation());
				matrices.scale(-scale, -scale, scale);
				Matrix4f matrix = matrices.peek().getPositionMatrix();

				// Локальный +Z после поворота камеры смотрит на камеру.
				// Кладём слои квадов чуть позади плоскости текста (и друг за другом),
				// чтобы подложка/полоска/заливка и текст не z-fight-ились между собой.
				// Чёрная полупрозрачная подложка.
				addQuad(buffer, matrix, -plateHalfWidth, plateTop, plateHalfWidth, plateBottom, -2.0f,
						0.0f, 0.0f, 0.0f, alpha);

				if (showBar) {
					float barHalfWidth = plateHalfWidth - padX;
					float barTop = textRenderer.fontHeight + barGap;
					float barBottom = barTop + barHeight;
					// Фон полоски: альфа привязана к фону плашки, но не ниже 0.45,
					// чтобы трек полоски не растворялся при прозрачном фоне.
					float trackAlpha = Math.max(alpha, 0.45f);
					addQuad(buffer, matrix, -barHalfWidth, barTop, barHalfWidth, barBottom, -1.0f,
							0.28f, 0.28f, 0.28f, trackAlpha);
					// Заливка по доле оставшегося времени (слева направо убывает).
					float filledHalfWidth = barHalfWidth * (float) timer.fractionRemaining(now);
					if (filledHalfWidth > 0.0f) {
						float r = ((textColor >> 16) & 0xFF) / 255.0f;
						float g = ((textColor >> 8) & 0xFF) / 255.0f;
						float b = (textColor & 0xFF) / 255.0f;
						addQuad(buffer, matrix, -barHalfWidth, barTop,
								-barHalfWidth + filledHalfWidth * 2.0f, barBottom, -0.5f, r, g, b, textAlpha);
					}
				}

				// Текст: слой NORMAL = depth test включён, сквозь стены не виден.
				int argbTextColor = (textAlphaByte << 24) | (textColor & 0xFFFFFF);
				textRenderer.draw(text, -textWidth / 2.0f, 0.0f, argbTextColor, false,
						matrix, immediate, TextLayerType.NORMAL, 0,
						LightmapTextureManager.MAX_LIGHT_COORDINATE);

				matrices.pop();
			}

			RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);
			RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
			RenderSystem.enableBlend();
			RenderSystem.defaultBlendFunc();
			RenderSystem.enableDepthTest();
			BufferRenderer.drawWithGlobalProgram(buffer.end());
			RenderSystem.disableBlend();
			// Флаш текстовых слоёв (depth test включён слоем NORMAL).
			immediate.draw();
		});
	}

	/**
	 * Добавляет прямоугольник в буфер в обе стороны обхода вершин:
	 * при отрицательном масштабе билборда порядок обхода разворачивается,
	 * и без cull-state один из них всегда окажется фронтальным.
	 */
	private static void addQuad(BufferBuilder buffer, Matrix4f matrix,
			float x1, float y1, float x2, float y2, float z, float r, float g, float b, float a) {
		buffer.vertex(matrix, x1, y1, z).color(r, g, b, a);
		buffer.vertex(matrix, x2, y1, z).color(r, g, b, a);
		buffer.vertex(matrix, x2, y2, z).color(r, g, b, a);
		buffer.vertex(matrix, x1, y2, z).color(r, g, b, a);

		buffer.vertex(matrix, x1, y2, z).color(r, g, b, a);
		buffer.vertex(matrix, x2, y2, z).color(r, g, b, a);
		buffer.vertex(matrix, x2, y1, z).color(r, g, b, a);
		buffer.vertex(matrix, x1, y1, z).color(r, g, b, a);
	}
}
