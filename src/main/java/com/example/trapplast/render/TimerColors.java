package com.example.trapplast.render;

/** Общие правила цвета текста по оставшемуся времени. */
public final class TimerColors {
	public static final int WHITE = 0xFFFFFF;
	public static final int YELLOW = 0xFFFF55;
	public static final int RED = 0xFF5555;

	private TimerColors() {
	}

	/**
	 * Цвет с учётом порогов: &gt; 5 c — белый, &lt;= 5 c — жёлтый, &lt;= 3 c — красный.
	 * Если смена цвета выключена в конфиге — всегда белый.
	 */
	public static int thresholdColor(double remainingSeconds, boolean colorEnabled) {
		if (!colorEnabled) {
			return WHITE;
		}
		if (remainingSeconds <= 3.0) {
			return RED;
		}
		if (remainingSeconds <= 5.0) {
			return YELLOW;
		}
		return WHITE;
	}
}
