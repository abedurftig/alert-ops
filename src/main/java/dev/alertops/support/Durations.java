package dev.alertops.support;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Short durations as entered in forms: {@code 90m}, {@code 4h}, {@code 7d}.
 */
public final class Durations {

	private static final Pattern DURATION = Pattern.compile("(\\d{1,4})([mhd])");

	private Durations() {
	}

	/** The duration, or {@code null} if the value is empty or cannot be parsed. */
	public static Duration parse(String value) {
		if (value == null) {
			return null;
		}
		Matcher m = DURATION.matcher(value.strip());
		if (!m.matches()) {
			return null;
		}
		long amount = Long.parseLong(m.group(1));
		return switch (m.group(2)) {
			case "m" -> Duration.ofMinutes(amount);
			case "h" -> Duration.ofHours(amount);
			default -> Duration.ofDays(amount);
		};
	}

	/** The shortest form {@link #parse} accepts ({@code 2d}, {@code 36h}, {@code 90m}); empty for {@code null}. */
	public static String format(Duration duration) {
		if (duration == null) {
			return "";
		}
		long minutes = duration.toMinutes();
		if (minutes % (24 * 60) == 0) {
			return (minutes / (24 * 60)) + "d";
		}
		if (minutes % 60 == 0) {
			return (minutes / 60) + "h";
		}
		return minutes + "m";
	}

}
