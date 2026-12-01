package dev.parkerlemery.tracker.common;

import java.net.URI;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.servlet.support.RequestContextUtils;

/** Redirects after a page action that htmx may have sent (such as a confirm-guarded delete button). */
public final class HtmxRedirects {

	public static final String HX_REQUEST = "HX-Request";

	public static final String HX_REDIRECT = "HX-Redirect";

	private HtmxRedirects() {
	}

	public static boolean isHtmx(HttpServletRequest request) {
		return "true".equals(request.getHeader(HX_REQUEST));
	}

	/**
	 * htmx gets 200 with {@code HX-Redirect}, and the browser then GETs {@code path}; a plain form
	 * post gets a 302. The {@code message} flash is saved for that next GET either way.
	 */
	public static ResponseEntity<Void> withFlash(HttpServletRequest request, HttpServletResponse response, String path,
			String message) {
		String target = request.getContextPath() + path;
		FlashMap flash = RequestContextUtils.getOutputFlashMap(request);
		flash.put("message", message);
		RequestContextUtils.saveOutputFlashMap(target, request, response);
		if (isHtmx(request)) {
			return ResponseEntity.ok().header(HX_REDIRECT, target).build();
		}
		return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(target)).build();
	}

}
