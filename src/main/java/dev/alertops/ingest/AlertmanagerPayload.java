package dev.alertops.ingest;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * Alertmanager webhook payload (version 4).
 *
 * @see <a href=
 * "https://prometheus.io/docs/alerting/latest/configuration/#webhook_config">webhook_config</a>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AlertmanagerPayload(String version, String groupKey, Integer truncatedAlerts, String status,
		String receiver, Map<String, String> groupLabels, Map<String, String> commonLabels,
		Map<String, String> commonAnnotations, String externalURL, @NotNull List<@Valid @NotNull AlertmanagerAlert> alerts) {

}
