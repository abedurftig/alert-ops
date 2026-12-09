package dev.alertops.notify;

import java.util.Arrays;
import java.util.List;

/**
 * Where a notification is sent: e.g. email to some addresses or a message to a Teams
 * channel. More types can be added with their own {@link NotificationSender}.
 *
 * @param target the recipients ({@code EMAIL}: comma-separated addresses) or channel ({@code TEAMS})
 */
public record NotificationOutput(Type type, String target) {

	public enum Type {

		EMAIL("Email"), TEAMS("Teams channel");

		private final String displayName;

		Type(String displayName) {
			this.displayName = displayName;
		}

		public String displayName() {
			return this.displayName;
		}

	}

	/** Email addresses of an {@code EMAIL} output. */
	public List<String> recipients() {
		return Arrays.stream(this.target.split("[,;\\s]+")).map(String::strip).filter(s -> !s.isEmpty()).toList();
	}

	@Override
	public String toString() {
		return this.type.displayName() + ": " + this.target;
	}

}
