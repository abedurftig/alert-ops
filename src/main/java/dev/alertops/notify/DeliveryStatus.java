package dev.alertops.notify;

public enum DeliveryStatus {

	PENDING("Pending"), SENT("Sent"), SKIPPED_SILENCED("Skipped: silenced"),
	SKIPPED_DISABLED("Skipped: notification disabled"), FAILED("Failed");

	private final String displayName;

	DeliveryStatus(String displayName) {
		this.displayName = displayName;
	}

	public String displayName() {
		return this.displayName;
	}

	public String cssClass() {
		return name().toLowerCase().replace('_', '-');
	}

}
