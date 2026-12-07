package dev.alertops.ingest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AlertmanagerAlert(@NotBlank String status, @NotNull Map<String, String> labels,
		Map<String, String> annotations, @NotNull Instant startsAt, Instant endsAt, String generatorURL,
		String fingerprint) {

	public AlertmanagerAlert {
		annotations = (annotations != null) ? annotations : Map.of();
	}

	public boolean isResolved() {
		return "resolved".equalsIgnoreCase(this.status);
	}

	/**
	 * Alertmanager sends {@code 0001-01-01T00:00:00Z} as endsAt for firing alerts.
	 */
	public Instant effectiveEndsAt() {
		return (this.endsAt != null && this.endsAt.isAfter(Instant.EPOCH)) ? this.endsAt : null;
	}

	public String alertname() {
		String name = this.labels.get("alertname");
		return (name != null && !name.isBlank()) ? name : "(unnamed)";
	}

	/**
	 * The fingerprint sent by Alertmanager, or a stable hash of the label set for older
	 * versions that do not send one.
	 */
	public String effectiveFingerprint() {
		if (this.fingerprint != null && !this.fingerprint.isBlank()) {
			return this.fingerprint;
		}
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			new TreeMap<>(this.labels).forEach((k, v) -> {
				digest.update(k.getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0xff);
				digest.update(String.valueOf(v).getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0xff);
			});
			return "sha256:" + HexFormat.of().formatHex(digest.digest(), 0, 8);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
