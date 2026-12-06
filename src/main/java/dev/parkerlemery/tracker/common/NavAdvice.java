package dev.parkerlemery.tracker.common;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Puts the current top-level section ({@code applications}, {@code dashboard}, {@code resumes}, or
 * null) in every page model as {@code navSection}, so the layout nav can mark the active link with
 * {@code aria-current="page"}. Thymeleaf 3.1 has no {@code #request}, hence the model attribute.
 */
@ControllerAdvice(annotations = Controller.class)
class NavAdvice {

	private static final String[] SECTIONS = { "applications", "dashboard", "resumes" };

	@ModelAttribute("navSection")
	String navSection(HttpServletRequest request) {
		return section(request.getRequestURI().substring(request.getContextPath().length()));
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

}
