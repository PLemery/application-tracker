package dev.parkerlemery.tracker.auth;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.WebAttributes;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.server.ResponseStatusException;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.common.BadRequestException;

/** Login and registration pages. The login POST itself is handled by Spring Security's form login. */
@Controller
class AuthPageController {

	static final String INVALID_MESSAGE = "Invalid email or password.";

	static final String LOCKED_MESSAGE = "Too many attempts. Try again in 15 minutes.";

	static final String PASSWORD_MISMATCH_MESSAGE = "The passwords do not match. Type the same password in both fields.";

	/** Select value meaning "use the free-text timezone field". */
	static final String OTHER_TIMEZONE = "OTHER";

	static final List<TimezoneOption> US_TIMEZONES = List.of(new TimezoneOption("America/New_York", "Eastern"),
			new TimezoneOption("America/Chicago", "Central"), new TimezoneOption("America/Denver", "Mountain"),
			new TimezoneOption("America/Phoenix", "Arizona"), new TimezoneOption("America/Los_Angeles", "Pacific"),
			new TimezoneOption("America/Anchorage", "Alaska"), new TimezoneOption("Pacific/Honolulu", "Hawaii"));

	private final UserService userService;

	private final AuthenticationConfiguration authenticationConfiguration;

	private final AppProperties properties;

	private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

	private final SecurityContextRepository contextRepository = new HttpSessionSecurityContextRepository();

	AuthPageController(UserService userService, AuthenticationConfiguration authenticationConfiguration,
			AppProperties properties) {
		this.userService = userService;
		this.authenticationConfiguration = authenticationConfiguration;
		this.properties = properties;
	}

	@ModelAttribute("registrationEnabled")
	boolean registrationEnabled() {
		return properties.registration().enabled();
	}

	@GetMapping("/")
	String root() {
		return "redirect:" + SecurityConfig.HOME;
	}

	@GetMapping("/login")
	String login(HttpServletRequest request, Model model) {
		if (hasFlag(request, "error")) {
			model.addAttribute("loginError", lastFailureWasLockout(request) ? LOCKED_MESSAGE : INVALID_MESSAGE);
		}
		model.addAttribute("loggedOut", hasFlag(request, "logout"));
		AppProperties.Demo demo = properties.demo();
		if (demo.enabled()) {
			// A public demo account: showing its configured credentials is the point.
			model.addAttribute("demoEmail", demo.email().trim());
			model.addAttribute("demoPassword", demo.password());
		}
		return "auth/login";
	}

	@GetMapping("/register")
	String registerForm(Model model) {
		requireRegistrationEnabled();
		return showRegisterForm(model, new RegisterForm(null, null, null, properties.defaultTimezone(), null), null);
	}

	@PostMapping("/register")
	String register(@ModelAttribute RegisterForm form, Model model, HttpServletRequest request,
			HttpServletResponse response) throws Exception {
		requireRegistrationEnabled();
		// Checked before anything else, so a mistyped password never creates an account.
		if (form.password() == null || !form.password().equals(form.confirmPassword())) {
			return showRegisterForm(model, form, PASSWORD_MISMATCH_MESSAGE);
		}
		String timezone = OTHER_TIMEZONE.equals(form.timezone()) ? form.otherTimezone() : form.timezone();
		try {
			userService.register(form.email(), form.password(), timezone);
		}
		catch (BadRequestException | EmailAlreadyRegisteredException ex) {
			return showRegisterForm(model, form, ex.getMessage());
		}
		signIn(form.email(), form.password(), request, response);
		return "redirect:" + SecurityConfig.HOME;
	}

	/**
	 * Logs the new user in through the shared authentication manager (so the usual events fire),
	 * rotates the session id against fixation, and persists the context in the session: in Spring
	 * Security 7 setting the {@link SecurityContextHolder} alone is not saved between requests.
	 */
	private void signIn(String email, String password, HttpServletRequest request, HttpServletResponse response)
			throws Exception {
		UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken.unauthenticated(email.trim(),
				password);
		token.setDetails(new WebAuthenticationDetails(request));
		Authentication auth = authenticationConfiguration.getAuthenticationManager().authenticate(token);
		SecurityContext context = contextHolder.createEmptyContext();
		context.setAuthentication(auth);
		contextHolder.setContext(context);
		if (request.getSession(false) != null) {
			request.changeSessionId();
		}
		contextRepository.saveContext(context, request, response);
	}

	private String showRegisterForm(Model model, RegisterForm form, String error) {
		boolean known = US_TIMEZONES.stream().anyMatch(zone -> zone.id().equals(form.timezone()));
		String selected = known ? form.timezone() : OTHER_TIMEZONE;
		String other = OTHER_TIMEZONE.equals(form.timezone()) ? form.otherTimezone() : known ? null : form.timezone();
		model.addAttribute("email", form.email());
		model.addAttribute("selectedTimezone", selected);
		model.addAttribute("otherTimezone", other);
		model.addAttribute("timezones", US_TIMEZONES);
		model.addAttribute("otherValue", OTHER_TIMEZONE);
		model.addAttribute("registerError", error);
		return "auth/register";
	}

	private void requireRegistrationEnabled() {
		if (!properties.registration().enabled()) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
	}

	/** {@code ?error} has no value; containers report it as "" and MockMvc as null, so check the key. */
	private static boolean hasFlag(HttpServletRequest request, String name) {
		return request.getParameterMap().containsKey(name);
	}

	private static boolean lastFailureWasLockout(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		return session != null
				&& session.getAttribute(WebAttributes.AUTHENTICATION_EXCEPTION) instanceof LockedException;
	}

	record RegisterForm(String email, String password, String confirmPassword, String timezone, String otherTimezone) {
	}

	record TimezoneOption(String id, String label) {
	}

}
