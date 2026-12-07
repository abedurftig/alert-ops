package dev.alertops.aggregate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Pre-computed geometry for a small inline SVG bar chart.
 */
public record Sparkline(int width, int height, long max, List<Bar> bars) {

	public static final int WIDTH = 144;

	public static final int HEIGHT = 28;

	public record Bar(double x, double y, double w, double h, long count, Instant start) {
	}

	public static Sparkline of(long[] counts, Instant from, Duration bucketSize) {
		long max = 0;
		for (long c : counts) {
			max = Math.max(max, c);
		}
		double slot = (double) WIDTH / counts.length;
		double barWidth = Math.max(1.0, slot - 1.0);
		List<Bar> bars = new ArrayList<>(counts.length);
		for (int i = 0; i < counts.length; i++) {
			double h = (max == 0 || counts[i] == 0) ? 0 : Math.max(2.0, (HEIGHT - 2.0) * counts[i] / max);
			bars.add(new Bar(round(i * slot), round(HEIGHT - h), round(barWidth), round(h), counts[i],
					from.plus(bucketSize.multipliedBy(i))));
		}
		return new Sparkline(WIDTH, HEIGHT, max, bars);
	}

	private static double round(double value) {
		return Math.round(value * 10.0) / 10.0;
	}

}
