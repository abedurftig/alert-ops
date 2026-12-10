package dev.alertops.support;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Minimal HTMX request/response helpers.
 */
public final class Htmx {

	public static final String REQUEST_HEADER = "HX-Request";

	private Htmx() {
	}

	public static boolean isHtmx(HttpServletRequest request) {
		return "true".equals(request.getHeader(REQUEST_HEADER))
				&& !"true".equals(request.getHeader("HX-History-Restore-Request"));
	}

	/** Full page navigation after a successful HTMX request. */
	public static void redirect(HttpServletResponse response, String path) {
		response.setHeader("HX-Redirect", path);
	}

}
