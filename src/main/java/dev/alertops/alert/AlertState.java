package dev.alertops.alert;

public enum AlertState {

	/** Alertmanager reports the alert as firing. */
	FIRING("Firing", true),

	/** Alertmanager resolved it and no manual confirmation is required. */
	RESOLVED("Resolved", false),

	/** Alertmanager resolved it, but a sticky rule requires an operator to confirm. */
	AWAITING_MANUAL_RESOLVE("Awaiting manual resolve", true),

	/** An operator resolved it in the UI. */
	MANUALLY_RESOLVED("Manually resolved", false);

	private final String displayName;

	private final boolean open;

	AlertState(String displayName, boolean open) {
		this.displayName = displayName;
		this.open = open;
	}

	public String displayName() {
		return this.displayName;
	}

	public boolean isOpen() {
		return this.open;
	}

	public String cssClass() {
		return name().toLowerCase().replace('_', '-');
	}

}
