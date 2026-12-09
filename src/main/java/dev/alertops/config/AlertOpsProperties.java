package dev.alertops.config;

import java.time.Duration;
import java.time.ZoneId;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("alertops")
public record AlertOpsProperties(Oidc oidc, @DefaultValue Retention retention, @DefaultValue Rules rules,
		@DefaultValue Silences silences, @DefaultValue Notifications notifications, @DefaultValue Ui ui) {

	public record Oidc(String realmUrl, String backchannelRealmUrl, String endSessionUri) {
	}

	public record Retention(@DefaultValue("30d") Duration inputEvents,
			@DefaultValue("180d") Duration resolvedOccurrences, @DefaultValue("0 15 3 * * *") String cron) {
	}

	public record Rules(@DefaultValue("30d") Duration reapplyWindow) {
	}

	/**
	 * @param maxDuration the longest a silence may last
	 * @param expiredShownFor how long expired silences are listed on the silences page
	 */
	public record Silences(@DefaultValue("30d") Duration maxDuration, @DefaultValue("7d") Duration expiredShownFor) {
	}

	/**
	 * @param pollInterval how often pending deliveries are checked besides being sent right
	 * after they were added (retries, leftovers after a restart)
	 * @param repeatCheckInterval how often due repeats are added
	 * @param maxAttempts attempts per delivery before it fails for good
	 * @param baseUrl public URL of the UI for links in messages, e.g. {@code https://alert-ops.example.com}
	 * @param deliveryRetention how long sent, skipped and failed deliveries are kept
	 */
	public record Notifications(@DefaultValue("15s") Duration pollInterval,
			@DefaultValue("30s") Duration repeatCheckInterval, @DefaultValue("5") int maxAttempts, String baseUrl,
			@DefaultValue("30d") Duration deliveryRetention) {
	}

	public record Ui(String zone) {

		public ZoneId zoneId() {
			return (this.zone == null || this.zone.isBlank()) ? ZoneId.systemDefault() : ZoneId.of(this.zone);
		}

	}

}
