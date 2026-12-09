package dev.parkerlemery.tracker.common;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import dev.parkerlemery.tracker.auth.AppUserPrincipal;
import dev.parkerlemery.tracker.ingest.InboxService;

/**
 * Puts the current top-level section ({@code applications}, {@code dashboard}, {@code resumes}, {@code inbox}, or
 * null) in every page model as {@code navSection}, so the layout nav can mark the active link with
 * {@code aria-current="page"}. Thymeleaf 3.1 has no {@code #request}, hence the model attribute.
 * <p>
 * Also {@code pendingInboxCount}: the signed-in user's emails waiting for review, for the nav's Inbox count (null
 * when signed out, and not counted for API requests, which render no page).
 */
@ControllerAdvice(annotations = Controller.class)
class NavAdvice {

	private static final String[] SECTIONS = { "applications", "dashboard", "resumes", "inbox" };

	private final InboxService inbox;

	NavAdvice(InboxService inbox) {
		this.inbox = inbox;
	}

	@ModelAttribute("navSection")
	String navSection(HttpServletRequest request) {
		return section(path(request));
	}

	@ModelAttribute("pendingInboxCount")
	Long pendingInboxCount(HttpServletRequest request) {
		if (path(request).startsWith("/api/")) {
			return null;
		}
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth != null && auth.getPrincipal() instanceof AppUserPrincipal user) {
			return inbox.pendingCount(user.id());
		}
		return null;
	}

	static String section(String path) {
		for (String section : SECTIONS) {
			String root = "/" + section;
			if (path.equals(root) || path.startsWith(root + "/")) {
				return section;
			}
		}
		return null;
	}

	private static String path(HttpServletRequest request) {
		return request.getRequestURI().substring(request.getContextPath().length());
	}

}
