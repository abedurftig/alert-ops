package dev.alertops.aggregate;

import java.time.Duration;
import java.util.Arrays;

public enum TimeWindow {

	LAST_24H("24h", "Last 24 hours", Duration.ofHours(24), 24),

	LAST_7D("7d", "Last 7 days", Duration.ofDays(7), 28),

	LAST_30D("30d", "Last 30 days", Duration.ofDays(30), 30);

	private final String key;

	private final String label;

	private final Duration duration;

	private final int buckets;

	TimeWindow(String key, String label, Duration duration, int buckets) {
		this.key = key;
		this.label = label;
		this.duration = duration;
		this.buckets = buckets;
	}

	public String key() {
		return this.key;
	}

	public String label() {
		return this.label;
	}

	public Duration duration() {
		return this.duration;
	}

	public int buckets() {
		return this.buckets;
	}

	public Duration bucketSize() {
		return this.duration.dividedBy(this.buckets);
	}

	public double days() {
		return this.duration.toMinutes() / 1440.0;
	}

	public static TimeWindow fromKey(String key) {
		return Arrays.stream(values()).filter(w -> w.key.equals(key)).findFirst().orElse(LAST_24H);
	}

}
