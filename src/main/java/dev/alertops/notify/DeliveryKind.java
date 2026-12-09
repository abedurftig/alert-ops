package dev.alertops.notify;

/**
 * Why a notification is sent.
 */
public enum DeliveryKind {

	/** A new occurrence started firing (or a sticky alert needs a manual resolve). */
	FIRING,

	/** The occurrence is still open after the notification's repeat interval. */
	REPEAT,

	/** The occurrence was resolved (upstream, or manually for sticky alerts). */
	RESOLVED,

	/** The aggregation group fired at least the threshold number of times within the window. */
	FLAPPING

}
