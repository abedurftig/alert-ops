package dev.alertops.support;

/**
 * Checks return paths taken from request parameters before redirecting to them.
 */
public final class LocalPaths {

	private LocalPaths() {
	}

	/** Only paths on this server are followed (no open redirect). */
	public static boolean isLocal(String path) {
		return path != null && path.startsWith("/") && !path.startsWith("//") && !path.contains("\\")
				&& path.chars().noneMatch(Character::isISOControl);
	}

}
