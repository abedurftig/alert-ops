package dev.alertops.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import dev.alertops.aggregate.Sparkline;
import dev.alertops.config.AlertOpsProperties;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Formatting helpers for templates, available as {@code ${@fmt...}}.
 */
@Component("fmt")
public class ViewHelpers {

	/** Labels that are shown in their own columns or carry little information in lists. */
	private static final Set<String> HIDDEN_IN_SUMMARY = Set.of("alertname", "severity", "prometheus",
			"alertgroup", "endpoint", "job", "service", "uid");

	private final Clock clock;

	private final ZoneId zone;

	private final DateTimeFormatter dateTime;

	private final DateTimeFormatter shortDateTime;

	public ViewHelpers(Clock clock, AlertOpsProperties properties) {
		this.clock = clock;
		this.zone = properties.ui().zoneId();
		this.dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(this.zone);
		this.shortDateTime = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(this.zone);
	}

	public String zone() {
		return this.zone.getId();
	}

	public String ts(Instant instant) {
		return (instant != null) ? this.dateTime.format(instant) : "–";
	}

	public String shortTs(Instant instant) {
		return (instant != null) ? this.shortDateTime.format(instant) : "–";
	}

	public String iso(Instant instant) {
		return (instant != null) ? instant.toString() : "";
	}

	public String ago(Instant instant) {
		if (instant == null) {
			return "–";
		}
		Duration d = Duration.between(instant, this.clock.instant());
		if (d.isNegative()) {
			return "in " + human(d.negated());
		}
		return human(d) + " ago";
	}

	public String duration(Instant start, Instant end) {
		if (start == null) {
			return "–";
		}
		return human(Duration.between(start, (end != null) ? end : this.clock.instant()));
	}

	public String human(Duration d) {
		long seconds = d.toSeconds();
		if (seconds < 60) {
			return seconds + "s";
		}
		if (seconds < 3600) {
			return d.toMinutes() + "m";
		}
		if (seconds < 86400) {
			long h = d.toHours();
			long m = d.toMinutesPart();
			return (m == 0) ? h + "h" : h + "h " + m + "m";
		}
		long days = d.toDays();
		long h = d.toHoursPart();
		return (h == 0) ? days + "d" : days + "d " + h + "h";
	}

	/** Compact {@code key=value} rendering of the labels that are not shown elsewhere. */
	public Map<String, String> summaryLabels(Map<String, String> labels) {
		return labels.entrySet()
			.stream()
			.filter(e -> !HIDDEN_IN_SUMMARY.contains(e.getKey()))
			.sorted(Map.Entry.comparingByKey())
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a,
					java.util.LinkedHashMap::new));
	}

	public Map<String, String> sorted(Map<String, String> map) {
		return new java.util.TreeMap<>(map);
	}

	public String sortedLabelsText(Map<String, String> labels) {
		return labels.entrySet()
			.stream()
			.sorted(Map.Entry.comparingByKey())
			.map(e -> e.getKey() + "=\"" + e.getValue() + "\"")
			.collect(Collectors.joining(", ", "{", "}"));
	}

	/** Inline SVG bar chart; all dynamic text is escaped. */
	public String sparkline(Sparkline sparkline) {
		StringBuilder svg = new StringBuilder();
		svg.append("<svg class=\"spark\" viewBox=\"0 0 %d %d\" width=\"%d\" height=\"%d\" role=\"img\" aria-label=\"%s\">"
			.formatted(sparkline.width(), sparkline.height(), sparkline.width(), sparkline.height(),
					HtmlUtils.htmlEscape("Peak " + sparkline.max() + " per bucket")));
		svg.append("<rect class=\"base\" x=\"0\" y=\"%d\" width=\"%d\" height=\"1\"></rect>"
			.formatted(sparkline.height() - 1, sparkline.width()));
		for (Sparkline.Bar bar : sparkline.bars()) {
			if (bar.count() > 0) {
				svg.append("<rect x=\"%s\" y=\"%s\" width=\"%s\" height=\"%s\"><title>%s</title></rect>".formatted(
						bar.x(), bar.y(), bar.w(), bar.h(),
						HtmlUtils.htmlEscape(shortTs(bar.start()) + ": " + bar.count())));
			}
		}
		return svg.append("</svg>").toString();
	}

	public String orDash(String value) {
		return (value == null || value.isEmpty()) ? "–" : value;
	}

}
