package dev.alertops.config;

import java.time.Duration;
import java.time.ZoneId;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("alertops")
public record AlertOpsProperties(Oidc oidc, @DefaultValue Retention retention, @DefaultValue Rules rules,
		@DefaultValue Ui ui) {

	public record Oidc(String realmUrl, String backchannelRealmUrl, String endSessionUri) {
	}

	public record Retention(@DefaultValue("30d") Duration notifications,
			@DefaultValue("180d") Duration resolvedOccurrences, @DefaultValue("0 15 3 * * *") String cron) {
	}

	public record Rules(@DefaultValue("30d") Duration reapplyWindow) {
	}

	public record Ui(String zone) {

		public ZoneId zoneId() {
			return (this.zone == null || this.zone.isBlank()) ? ZoneId.systemDefault() : ZoneId.of(this.zone);
		}

	}

}
