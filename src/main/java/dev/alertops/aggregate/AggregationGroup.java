package dev.alertops.aggregate;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.alertops.silence.Silence;
import dev.alertops.silence.SilenceService;

/**
 * One group of occurrences sharing the same values for the group-by labels.
 *
 * @param labels group-by label name to value ({@code ""} when the label is absent)
 * @param fireCount number of firing episodes that started within the window
 * @param firesPer24h average number of firing episodes per 24 hours in the window
 * @param silencedBy active silences whose matchers all match the group's label values
 */
public record AggregationGroup(Map<String, String> labels, long fireCount, double firesPer24h, long firingNow,
		long awaiting, Instant firstFired, Instant lastFired, Sparkline sparkline, String drillUrl,
		List<Silence> silencedBy) {

	public boolean isSilenced() {
		return !this.silencedBy.isEmpty();
	}

	/** Tooltip text naming the silences, one per line. */
	public String silencedText() {
		return this.silencedBy.stream().map(Silence::describe).collect(Collectors.joining("\n", "Silenced by\n", ""));
	}

	static final class Builder {

		private final List<String> key;

		private final long fireCount;

		private final long firingNow;

		private final long awaiting;

		private final Instant firstFired;

		private final Instant lastFired;

		private final long[] buckets;

		Builder(List<String> key, long fireCount, long firingNow, long awaiting, Instant firstFired,
				Instant lastFired, int bucketCount) {
			this.key = key;
			this.fireCount = fireCount;
			this.firingNow = firingNow;
			this.awaiting = awaiting;
			this.firstFired = firstFired;
			this.lastFired = lastFired;
			this.buckets = new long[bucketCount];
		}

		List<String> key() {
			return this.key;
		}

		void addToBucket(int index, long count) {
			if (index >= 0 && index < this.buckets.length) {
				this.buckets[index] += count;
			}
		}

		AggregationGroup build(AggregationQuery query, Instant from, Duration bucketSize, String drillUrl,
				List<Silence.Compiled> activeSilences) {
			Map<String, String> labels = new LinkedHashMap<>();
			for (int i = 0; i < query.groupBy().size(); i++) {
				labels.put(query.groupBy().get(i), this.key.get(i));
			}
			double perDay = Math.round(this.fireCount / query.window().days() * 10.0) / 10.0;
			return new AggregationGroup(labels, this.fireCount, perDay, this.firingNow, this.awaiting,
					this.firstFired, this.lastFired, Sparkline.of(this.buckets, from, bucketSize), drillUrl,
					SilenceService.matchingGroup(activeSilences, labels));
		}

	}

}
