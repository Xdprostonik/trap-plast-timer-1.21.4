package com.example.trapplast.timer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import com.example.trapplast.config.ModConfig;

/**
 * Хранилище активных таймеров и логика детектирования активаций.
 *
 * <p>Свои постройки: {@link #onOwnUse} вызывается из UseItemCallback.
 * Чужие постройки: {@link #onEnemySwing} вызывается из миксина в
 * EntityAnimationS2CPacket и из тикового поллинга прогресса взмаха;
 * дубли одного взмаха склеиваются дедупликацией по владельцу/времени/позиции.
 *
 * <p>Весь доступ — только с клиентского потока, синхронизация не нужна.
 */
public final class TimerManager {
	public static final TimerManager INSTANCE = new TimerManager();

	/** Сколько вражеских таймеров держим максимум (страховка от спама взмахами). */
	private static final int MAX_ENEMY_TIMERS = 48;
	/** Окно дедупликации одного взмаха (пакет + поллинг): 1.5 c. */
	private static final long DEDUP_WINDOW_MS = 1500L;
	private static final double DEDUP_RADIUS = 2.5;
	/** Дальность рейкаста при цели в блок под трапку/пласт. */
	private static final double ANCHOR_RAYCAST_RANGE = 6.0;

	private final Map<TimerKind, ActiveTimer> ownTimers = new EnumMap<>(TimerKind.class);
	private final List<ActiveTimer> enemyTimers = new ArrayList<>();
	/** Предыдущее состояние взмаха руки по UUID игрока — для поллинга переходов false-&gt;true. */
	private final Map<UUID, Boolean> prevHandSwinging = new HashMap<>();

	private TimerManager() {
	}

	// ------------------------------------------------------------------ свои

	public void onOwnUse(TimerKind kind, PlayerEntity player) {
		ModConfig config = ModConfig.get();
		if (!config.enabled || !config.isKindEnabled(kind)) {
			return;
		}
		String name = player.getName().getString();
		ownTimers.put(kind, new ActiveTimer(kind, true, player.getUuid(), name, null,
				System.currentTimeMillis(), kind.durationSeconds(config)));
	}

	// --------------------------------------------------------------- вражеские

	/**
	 * Взмах руки другого игрока предметом-трапкой/пластом.
	 * Позиция постройки оценивается рейкастом от глаз игрока по его взгляду:
	 * если упёрлись в блок — плашка над этим блоком, иначе — перед игроком.
	 */
	public void onEnemySwing(PlayerEntity player, Hand hand, World world) {
		ModConfig config = ModConfig.get();
		if (!config.enabled || player == null || world == null) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player != null && player.getUuid().equals(client.player.getUuid())) {
			return;
		}

		ItemStack stack = player.getStackInHand(hand);
		TimerKind kind = ItemDetector.detect(stack, config);
		if (kind == null || !config.isKindEnabled(kind)) {
			return;
		}

		long now = System.currentTimeMillis();
		Vec3d anchor = computeAnchor(player, world);
		UUID ownerUuid = player.getUuid();

		// Дедупликация: тот же взмах может прийти и пакетом, и поллингом.
		Iterator<ActiveTimer> it = enemyTimers.iterator();
		while (it.hasNext()) {
			ActiveTimer existing = it.next();
			if (existing.kind == kind
					&& ownerUuid.equals(existing.ownerUuid)
					&& now - existing.startMillis < DEDUP_WINDOW_MS
					&& existing.pos != null
					&& existing.pos.distanceTo(anchor) < DEDUP_RADIUS) {
				it.remove();
				break;
			}
		}

		enemyTimers.add(new ActiveTimer(kind, false, ownerUuid, player.getName().getString(),
				anchor, now, kind.durationSeconds(config)));

		while (enemyTimers.size() > MAX_ENEMY_TIMERS) {
			enemyTimers.remove(0);
		}
	}

	private static Vec3d computeAnchor(PlayerEntity player, World world) {
		Vec3d eye = player.getEyePos();
		Vec3d look = player.getRotationVec(1.0f);
		Vec3d end = eye.add(look.x * ANCHOR_RAYCAST_RANGE, look.y * ANCHOR_RAYCAST_RANGE, look.z * ANCHOR_RAYCAST_RANGE);

		BlockHitResult hit = world.raycast(new RaycastContext(eye, end,
				RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
		if (hit.getType() == HitResult.Type.BLOCK) {
			// Центр блока + подъём над ним: плашка висит чуть выше самой постройки.
			return Vec3d.ofCenter(hit.getBlockPos()).add(0.0, 0.65, 0.0);
		}

		// Блок не под прицелом — ставим точку перед игроком по горизонтали взгляда.
		Vec3d horizontal = new Vec3d(look.x, 0.0, look.z);
		if (horizontal.lengthSquared() < 1.0E-4) {
			double yawRad = Math.toRadians(player.getYaw());
			horizontal = new Vec3d(-Math.sin(yawRad), 0.0, Math.cos(yawRad));
		} else {
			horizontal = horizontal.normalize();
		}
		return player.getPos().add(horizontal.x * 1.5, 1.4, horizontal.z * 1.5);
	}

	// -------------------------------------------------------------- тик/поллинг

	/**
	 * Вызывается каждый клиентский тик: поллинг взмахов рук чужих игроков
	 * (подстраховка на случай, если сервер не шлёт EntityAnimationS2CPacket)
	 * и чистка протухших таймеров.
	 */
	public void onClientTick(MinecraftClient client) {
		cleanup();
		if (client.world == null || client.player == null) {
			prevHandSwinging.clear();
			return;
		}
		if (!ModConfig.get().enabled) {
			prevHandSwinging.clear();
			return;
		}

		List<UUID> seen = new ArrayList<>();
		for (PlayerEntity player : client.world.getPlayers()) {
			if (player == client.player) {
				continue;
			}
			UUID uuid = player.getUuid();
			seen.add(uuid);

			// Прогресс взмаха > 0 ровно пока рука поднята (метод надёжнее прямого поля).
			boolean swinging = player.getHandSwingProgress(1.0f) > 0.0f;
			boolean prev = prevHandSwinging.getOrDefault(uuid, false);
			if (swinging && !prev) {
				Hand hand = guessHand(player);
				if (hand != null) {
					onEnemySwing(player, hand, client.world);
				}
			}
			prevHandSwinging.put(uuid, swinging);
		}
		prevHandSwinging.keySet().retainAll(seen);
	}

	/** Какая рука поднята: та, в которой лежит трапка/пласт (главная в приоритете). */
	private Hand guessHand(PlayerEntity player) {
		ModConfig config = ModConfig.get();
		if (ItemDetector.detect(player.getMainHandStack(), config) != null) {
			return Hand.MAIN_HAND;
		}
		if (ItemDetector.detect(player.getOffHandStack(), config) != null) {
			return Hand.OFF_HAND;
		}
		return null;
	}

	// ------------------------------------------------------------------ запросы

	public void cleanup() {
		long now = System.currentTimeMillis();
		ownTimers.values().removeIf(timer -> timer.isExpired(now));
		enemyTimers.removeIf(timer -> timer.isExpired(now));
	}

	public void clearAll() {
		ownTimers.clear();
		enemyTimers.clear();
		prevHandSwinging.clear();
	}

	/** Активные свои таймеры в фиксированном порядке: трапка, затем пласт. */
	public List<ActiveTimer> getOwnTimers(long nowMillis) {
		List<ActiveTimer> result = new ArrayList<>(2);
		for (TimerKind kind : TimerKind.values()) {
			ActiveTimer timer = ownTimers.get(kind);
			if (timer != null && !timer.isExpired(nowMillis)) {
				result.add(timer);
			}
		}
		return result;
	}

	/** Снапшот активных вражеских таймеров (можно итерировать при рендере). */
	public List<ActiveTimer> getEnemyTimers(long nowMillis) {
		List<ActiveTimer> result = new ArrayList<>(enemyTimers.size());
		for (ActiveTimer timer : enemyTimers) {
			if (!timer.isExpired(nowMillis)) {
				result.add(timer);
			}
		}
		return result;
	}
}
