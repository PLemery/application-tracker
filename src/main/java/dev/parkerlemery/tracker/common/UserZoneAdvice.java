package dev.parkerlemery.tracker.common;

import java.time.ZoneId;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import dev.parkerlemery.tracker.auth.AppUserPrincipal;
import dev.parkerlemery.tracker.auth.UserService;

/** Puts the signed-in user's timezone in every page model as {@code userZone}, for date display. */
@ControllerAdvice(annotations = Controller.class)
class UserZoneAdvice {

	private final UserService users;

	private final ZoneId defaultZone;

	UserZoneAdvice(UserService users, AppProperties properties) {
		this.users = users;
		this.defaultZone = ZoneId.of(properties.defaultTimezone());
	}

	@ModelAttribute("userZone")
	ZoneId userZone() {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth != null && auth.getPrincipal() instanceof AppUserPrincipal user) {
			return users.timezoneOf(user.id());
		}
		return defaultZone;
	}

}
