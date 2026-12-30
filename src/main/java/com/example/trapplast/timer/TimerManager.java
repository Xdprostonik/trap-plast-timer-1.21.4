package com.example.trapplast.timer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import com.example.trapplast.config.ModConfig;

/**
 * Хранилище активных таймеров и логика детектирования активаций.
 *
 * <p>Свои постройки: {@link #onOwnUse} вызывается из UseItemCallback.
 *
 * <p>Чужие постройки ловятся тремя триггерами (все — в клиентском тике/пакетах):
 * <ol>
 *   <li>пакет {@code EntityAnimationS2CPacket} (миксин) и поллинг прогресса взмаха;</li>
 *   <li><b>уменьшение стака в руке</b>: сервер часто не шлёт взмах, а просто списывает
 *       предмет из руки другого игрока — отслеживаем MAIN_HAND/OFF_HAND каждый тик;</li>
 *   <li><b>резкое появление блоков</b> вокруг игрока с ломом/ламинарией в руке
 *       (стена/коробка трапки за 1 тик).</li>
 * </ol>
 * Дубли одной активации от разных триггеров склеивает дедупликация по владельцу/типу/времени.
 *
 * <p>Весь доступ — только с клиентского потока, синхронизация не нужна.
 */
public final class TimerManager {
	public static final TimerManager INSTANCE = new TimerManager();

	/** Сколько вражеских таймеров держим максимум (страховка от спама). */
	private static final int MAX_ENEMY_TIMERS = 48;
	/** Окно дедупликации одной активации от разных триггеров: 2 c. */
	private static final long DEDUP_WINDOW_MS = 2000L;
	/** Дальность рейкаста при цели в блок под трапку (триггер взмаха). */
	private static final double ANCHOR_RAYCAST_RANGE = 6.0;
	/** Пласт: якорь на 2.5 блока перед игроком по взгляду. */
	private static final double PLAST_ANCHOR_DISTANCE = 2.5;
	/** Сколько новых блоков за тик считать «появившейся постройкой» (коробка/стена). */
	private static final int BLOCK_TRIGGER_THRESHOLD = 3;
	/** Радиус вокруг игрока для поиска появившихся блоков. */
	private static final int BLOCK_SCAN_RADIUS = 4;
	/** Кулдаун блочного триггера на одного игрока. */
	private static final long BLOCK_TRIGGER_COOLDOWN_MS = 2000L;

	private final Map<TimerKind, ActiveTimer> ownTimers = new EnumMap<>(TimerKind.class);
	private final List<ActiveTimer> enemyTimers = new ArrayList<>();
	/** Состояние отслеживания по UUID чужих игроков (снепшоты рук, слот, блоки). */
	private final Map<UUID, PlayerTrack> tracks = new HashMap<>();

	private TimerManager() {
	}

	/** Снепшоты одного чужого игрока за прошлые тики. */
	private static final class PlayerTrack {
		boolean prevSwinging;
		// Стаки в руках сейчас минус 1 и 2 тика назад (копии).
		ItemStack mainPrev = ItemStack.EMPTY;
		ItemStack mainPrev2 = ItemStack.EMPTY;
		ItemStack offPrev = ItemStack.EMPTY;
		ItemStack offPrev2 = ItemStack.EMPTY;
		int prevSelectedSlot = -1;
		/** Непустые блоки вокруг игрока в прошлом тике (упакованные BlockPos.asLong), null если не сканировали. */
		Set<Long> blocksPrev;
		long lastBlockTriggerMs;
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
	 * Взмах руки другого игрока предметом-трапкой/пластом (пакет анимации / поллинг взмаха).
	 * Позиция: трапка — рейкаст от глаз по взгляду (блок под прицелом) или над игроком,
	 * пласт — точка на 2.5 блока перед игроком по вектору взгляда.
	 */
	public void onEnemySwing(PlayerEntity player, Hand hand, World world) {
		ModConfig config = ModConfig.get();
		if (!config.enabled || player == null || world == null) {
			return;
		}
		if (isSelf(player)) {
			return;
		}

		ItemStack stack = player.getStackInHand(hand);
		TimerKind kind = ItemDetector.detect(stack, config);
		if (kind == null || !config.isKindEnabled(kind)) {
			return;
		}

		addEnemyTimer(player, kind, computeAnchor(player, world, kind), System.currentTimeMillis());
	}

	/** Общий путь добавления вражеского таймера с дедупликацией одной активации. */
	private void addEnemyTimer(PlayerEntity player, TimerKind kind, Vec3d anchor, long now) {
		ModConfig config = ModConfig.get();
		if (!config.isKindEnabled(kind)) {
			return;
		}
		UUID ownerUuid = player.getUuid();

		// Одна активация может прийти сразу несколькими триггерами (пакет, взмах,
		// списание стака, блоки) — оставляем самый свежий якорь.
		Iterator<ActiveTimer> it = enemyTimers.iterator();
		while (it.hasNext()) {
			ActiveTimer existing = it.next();
			if (existing.kind == kind
					&& ownerUuid.equals(existing.ownerUuid)
					&& now - existing.startMillis < DEDUP_WINDOW_MS) {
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

	private static boolean isSelf(PlayerEntity player) {
		MinecraftClient client = MinecraftClient.getInstance();
		return client.player != null && player.getUuid().equals(client.player.getUuid());
	}

	/**
	 * Якорь плашки для триггера взмаха:
	 * пласта — 2.5 блока перед игроком по взгляду; трапки — блок под прицелом, иначе над игроком.
	 */
	private static Vec3d computeAnchor(PlayerEntity player, World world, TimerKind kind) {
		if (kind == TimerKind.PLAST) {
			Vec3d eye = player.getEyePos();
			Vec3d look = player.getRotationVector();
			return eye.add(look.x * PLAST_ANCHOR_DISTANCE, look.y * PLAST_ANCHOR_DISTANCE,
					look.z * PLAST_ANCHOR_DISTANCE);
		}

		Vec3d eye = player.getEyePos();
		Vec3d look = player.getRotationVec(1.0f);
		Vec3d end = eye.add(look.x * ANCHOR_RAYCAST_RANGE, look.y * ANCHOR_RAYCAST_RANGE,
				look.z * ANCHOR_RAYCAST_RANGE);
		BlockHitResult hit = world.raycast(new RaycastContext(eye, end,
				RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
		if (hit.getType() == HitResult.Type.BLOCK) {
			// Центр блока + 1.5: плашка парит над верхней гранью блока/крышей коробки,
			// а не внутри сплошных блоков, где её перекрыл бы depth test.
			return Vec3d.ofCenter(hit.getBlockPos()).add(0.0, 1.5, 0.0);
		}
		return player.getPos().add(0.0, 2.8, 0.0);
	}

	/** Якорь для триггера уменьшения стака: трапка — над игроком, пласт — перед игроком. */
	private static Vec3d anchorForStackTrigger(PlayerEntity player, TimerKind kind) {
		if (kind == TimerKind.PLAST) {
			Vec3d eye = player.getEyePos();
			Vec3d look = player.getRotationVector();
			return eye.add(look.x * PLAST_ANCHOR_DISTANCE, look.y * PLAST_ANCHOR_DISTANCE,
					look.z * PLAST_ANCHOR_DISTANCE);
		}
		// Над крышей коробки 5x5x5: +2.8 от ног — плашка не уходит внутрь стен.
		return player.getPos().add(0.0, 2.8, 0.0);
	}

	// -------------------------------------------------------------- тик/поллинг

	/**
	 * Вызывается каждый клиентский тик: триггеры по взмаху, по уменьшению стака в руке
	 * и по появившимся блокам; плюс чистка протухших таймеров.
	 */
	public void onClientTick(MinecraftClient client) {
		cleanup();
		if (client.world == null || client.player == null) {
			tracks.clear();
			return;
		}
		ModConfig config = ModConfig.get();
		if (!config.enabled) {
			tracks.clear();
			return;
		}

		List<UUID> seen = new ArrayList<>();
		for (PlayerEntity player : client.world.getPlayers()) {
			if (player == client.player) {
				continue;
			}
			UUID uuid = player.getUuid();
			seen.add(uuid);

			PlayerTrack track = tracks.computeIfAbsent(uuid, id -> new PlayerTrack());
			ItemStack mainNow = player.getStackInHand(Hand.MAIN_HAND);
			ItemStack offNow = player.getStackInHand(Hand.OFF_HAND);

			// --- Триггер 1: прогресс взмаха (пакет анимации приходит сюда же через миксин) ---
			boolean swinging = player.getHandSwingProgress(1.0f) > 0.0f;
			if (swinging && !track.prevSwinging) {
				Hand hand = guessHand(player, config);
				if (hand != null) {
					onEnemySwing(player, hand, client.world);
				}
			}

			// --- Триггеры 2 и 3: списание стака / появившиеся блоки (настраиваемый детект) ---
			if (config.stackDecreaseDetection) {
				boolean swapped = mainNow.isOf(track.offPrev.getItem()) && !track.offPrev.isEmpty()
						&& offNow.isOf(track.mainPrev.getItem()) && !track.mainPrev.isEmpty()
						&& track.offPrev.getItem() != track.mainPrev.getItem();
				processHandDecrease(player, client, track, Hand.MAIN_HAND, mainNow, swapped);
				processHandDecrease(player, client, track, Hand.OFF_HAND, offNow, swapped);
				processBlockChange(player, client, track, mainNow, offNow);
			} else {
				track.blocksPrev = null;
			}

			// --- Ротация снепшотов на следующий тик ---
			track.mainPrev2 = track.mainPrev;
			track.mainPrev = mainNow.copy();
			track.offPrev2 = track.offPrev;
			track.offPrev = offNow.copy();
			track.prevSwinging = swinging;
			track.prevSelectedSlot = player.getInventory().selectedSlot;
		}
		tracks.keySet().retainAll(seen);
	}

	/**
	 * Триггер уменьшения стака: в прошлом тике в руке была трапка/пласт, теперь стака
	 * стало на 1 меньше (или он исчез). Предмет должен был стабильно лежать в руке
	 * минимум 2 тика — это отсекает смену слота хотбара и прочие артефакты.
	 */
	private void processHandDecrease(PlayerEntity player, MinecraftClient client, PlayerTrack track,
			Hand hand, ItemStack now, boolean swapped) {
		if (swapped) {
			return;
		}
		ItemStack prev = hand == Hand.MAIN_HAND ? track.mainPrev : track.offPrev;
		ItemStack prev2 = hand == Hand.MAIN_HAND ? track.mainPrev2 : track.offPrev2;
		if (prev.isEmpty()) {
			return;
		}
		// Стабильность: тот же предмет и количество ещё тик назад.
		if (prev2.isEmpty() || !prev2.isOf(prev.getItem()) || prev2.getCount() != prev.getCount()) {
			return;
		}
		// Смена выбранного слота объясняет пропажу предмета из главной руки.
		if (hand == Hand.MAIN_HAND
				&& track.prevSelectedSlot != player.getInventory().selectedSlot) {
			return;
		}

		int prevCount = prev.getCount();
		int nowCount = now.isOf(prev.getItem()) ? now.getCount() : 0;
		int decreased = prevCount - nowCount;
		if (decreased <= 0) {
			return;
		}
		if (decreased != 1 && nowCount != 0) {
			return;
		}

		TimerKind kind = kindForStackTrigger(prev, ModConfig.get());
		if (kind == null) {
			return;
		}
		// Игрок просто выбросил предмет (Q) — рядом появился ItemEntity, это не активация.
		if (isDroppedNear(player, client, prev.getItem(), decreased)) {
			return;
		}
		// Взмах уже пойман пакетом/поллингом полсекунды назад — у него якорь точнее
		// (рейкаст), не затираем его более грубым стак-якорем.
		long nowMs = System.currentTimeMillis();
		for (ActiveTimer existing : enemyTimers) {
			if (existing.kind == kind
					&& player.getUuid().equals(existing.ownerUuid)
					&& nowMs - existing.startMillis < 700L) {
				return;
			}
		}

		addEnemyTimer(player, kind, anchorForStackTrigger(player, kind), nowMs);
	}

	/**
	 * Тип для стак/блочных триггеров: сначала кастом-детект ({@link ItemDetector}),
	 * иначе сам факт списания базового предмета (лома/ламинарии) — сервер мог не
	 * прислать ни взмаха, ни кастомных данных, которые мы умеем проверить.
	 */
	private static TimerKind kindForStackTrigger(ItemStack stack, ModConfig config) {
		TimerKind detected = ItemDetector.detect(stack, config);
		if (detected != null) {
			return detected;
		}
		if (stack.isOf(Items.NETHERITE_SCRAP)) {
			return TimerKind.TRAP;
		}
		if (stack.isOf(Items.DRIED_KELP)) {
			return TimerKind.PLAST;
		}
		return null;
	}

	/** Лежит ли рядом выпавший предмет того же типа (игрок нажал Q, а не активировал). */
	private static boolean isDroppedNear(PlayerEntity player, MinecraftClient client,
			Item item, int decreased) {
		Vec3d pos = player.getPos();
		Box box = new Box(pos.x - 2.5, pos.y - 1.0, pos.z - 2.5, pos.x + 2.5, pos.y + 2.0, pos.z + 2.5);
		int needed = Math.max(1, decreased);
		List<ItemEntity> dropped = client.world.getEntitiesByType(ItemEntity.class, box,
				entity -> entity.getStack().isOf(item) && entity.getStack().getCount() >= needed);
		return !dropped.isEmpty();
	}

	/**
	 * Триггер по блокам: игрок держит лом/ламинарию, и за тик вокруг него появилось
	 * минимум {@link #BLOCK_TRIGGER_THRESHOLD} новых непустых блоков (коробка трапки).
	 * Якорь плашки — геометрический центр появившихся блоков.
	 */
	private void processBlockChange(PlayerEntity player, MinecraftClient client, PlayerTrack track,
			ItemStack mainNow, ItemStack offNow) {
		ModConfig config = ModConfig.get();
		TimerKind heldKind = kindForStackTrigger(mainNow, config);
		if (heldKind == null) {
			heldKind = kindForStackTrigger(offNow, config);
		}
		if (heldKind == null) {
			heldKind = kindForStackTrigger(track.mainPrev, config);
		}
		if (heldKind == null) {
			heldKind = kindForStackTrigger(track.offPrev, config);
		}
		if (heldKind == null || !config.isKindEnabled(heldKind)) {
			track.blocksPrev = null;
			return;
		}

		Set<Long> current = scanBlocksAround(player, client);
		if (track.blocksPrev != null) {
			Set<Long> appeared = new HashSet<>(current);
			appeared.removeAll(track.blocksPrev);
			long now = System.currentTimeMillis();
			if (appeared.size() >= BLOCK_TRIGGER_THRESHOLD
					&& now - track.lastBlockTriggerMs > BLOCK_TRIGGER_COOLDOWN_MS) {
				track.lastBlockTriggerMs = now;
				addEnemyTimer(player, heldKind, centroidOf(appeared), now);
			}
		}
		track.blocksPrev = current;
	}

	private static Set<Long> scanBlocksAround(PlayerEntity player, MinecraftClient client) {
		BlockPos center = player.getBlockPos();
		Set<Long> blocks = new HashSet<>();
		for (int x = -BLOCK_SCAN_RADIUS; x <= BLOCK_SCAN_RADIUS; x++) {
			for (int z = -BLOCK_SCAN_RADIUS; z <= BLOCK_SCAN_RADIUS; z++) {
				for (int y = -1; y <= 2; y++) {
					BlockPos pos = center.add(x, y, z);
					if (!client.world.getBlockState(pos).isAir()) {
						blocks.add(pos.asLong());
					}
				}
			}
		}
		return blocks;
	}

	/**
	 * Центр появившихся блоков по XZ, а по Y — над самой верхней частью коробки:
	 * центр трапки внутри сплошных блоков 5x5x5 при включённом depth test
	 * перекрыт стенками, поэтому плашка парит чуть выше крыши.
	 */
	private static Vec3d centroidOf(Set<Long> blocks) {
		double sumX = 0.0;
		double sumZ = 0.0;
		double maxCenterY = Double.NEGATIVE_INFINITY;
		for (long packed : blocks) {
			Vec3d center = Vec3d.ofCenter(BlockPos.fromLong(packed));
			sumX += center.x;
			sumZ += center.z;
			maxCenterY = Math.max(maxCenterY, center.y);
		}
		int n = Math.max(1, blocks.size());
		return new Vec3d(sumX / n, maxCenterY + 1.1, sumZ / n);
	}

	/** Какая рука поднята: та, в которой лежит трапка/пласт (главная в приоритете). */
	private Hand guessHand(PlayerEntity player, ModConfig config) {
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
		tracks.clear();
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
