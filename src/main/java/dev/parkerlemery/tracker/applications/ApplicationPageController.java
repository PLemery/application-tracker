package dev.parkerlemery.tracker.applications;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import dev.parkerlemery.tracker.auth.UserService;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.CurrentUserId;
import dev.parkerlemery.tracker.common.HtmxRedirects;
import dev.parkerlemery.tracker.companies.CompanyService;
import dev.parkerlemery.tracker.resumes.ResumeService;

/**
 * The applications pages. The list takes the same query parameters as the list API. The add and
 * edit forms re-render with field errors (status 200, like the register form); the edit form is
 * last-write-wins. The detail page and its actions are in {@link ApplicationDetailController}.
 */
@Controller
@RequestMapping("/applications")
class ApplicationPageController {

	static final String HX_REQUEST = HtmxRedirects.HX_REQUEST;

	static final String HX_HISTORY_RESTORE = "HX-History-Restore-Request";

	static final String ADDED = "Application added";

	static final String UPDATED = "Application updated";

	static final String DELETED = "Application deleted";

	private static final String FORM = "form";

	private final ApplicationQueryRepository queries;

	private final JobApplicationService applications;

	private final CompanyService companies;

	private final ResumeService resumes;

	private final UserService users;

	private final Clock clock;

	ApplicationPageController(ApplicationQueryRepository queries, JobApplicationService applications,
			CompanyService companies, ResumeService resumes, UserService users, Clock clock) {
		this.queries = queries;
		this.applications = applications;
		this.companies = companies;
		this.resumes = resumes;
		this.users = users;
		this.clock = clock;
	}

	/**
	 * Full page, or only the {@code results} fragment for an htmx request. An htmx history restore
	 * replaces the whole body, so it gets the full page.
	 */
	@GetMapping
	String list(@CurrentUserId long userId, ApplicationSearchParams params, HttpServletRequest request,
			HttpServletResponse response, Model model) {
		ApplicationSearch search = params.toSearch();
		ApplicationPage results = queries.search(userId, search);
		// Chip counts follow the search text; the "no applications yet" state needs the unfiltered total.
		Map<ApplicationStatus, Long> counts = queries.countByStatus(userId, search.q());
		long totalForUser = sum(search.hasText() ? queries.countByStatus(userId) : counts);

		model.addAttribute("search", search);
		model.addAttribute("results", results);
		model.addAttribute("counts", counts);
		model.addAttribute("totalForUser", totalForUser);
		model.addAttribute("totalMatching", sum(counts));
		model.addAttribute("noMatchMessage", noMatchMessage(search));
		model.addAttribute("filtered", !search.statuses().isEmpty() || search.hasText());
		model.addAttribute("totalPages", Math.max(1, (results.total() + search.size() - 1) / search.size()));
		model.addAttribute("links", new ListLinks(search));
		model.addAttribute("statuses", ApplicationStatus.values());
		model.addAttribute("sorts", ApplicationSort.values());

		// The same URL serves a fragment and a page: caches must key on the header.
		response.addHeader(HttpHeaders.VARY, HX_REQUEST);
		boolean fragment = "true".equals(request.getHeader(HX_REQUEST))
				&& !"true".equals(request.getHeader(HX_HISTORY_RESTORE));
		return fragment ? "applications/list :: results" : "applications/list";
	}

	@GetMapping("/new")
	String newForm(@CurrentUserId long userId, Model model) {
		return showForm(userId, null, ApplicationForm.blank(users.timezoneOf(userId), clock), model);
	}

	@PostMapping
	String create(@CurrentUserId long userId, @Valid @ModelAttribute(FORM) ApplicationForm form,
			BindingResult binding, Model model, RedirectAttributes redirect) {
		CreateApplicationCommand cmd = null;
		try {
			cmd = form.toCreateCommand(users.timezoneOf(userId), clock);
		}
		catch (BadRequestException ex) {
			binding.rejectValue("statusDate", "statusDate.invalid", ex.getMessage());
		}
		if (!binding.hasErrors()) {
			try {
				long id = applications.create(userId, cmd).id();
				redirect.addFlashAttribute("message", ADDED);
				return "redirect:/applications/" + id;
			}
			catch (ConflictException | BadRequestException ex) {
				reject(binding, ex);
			}
		}
		return showForm(userId, null, form, model);
	}

	@GetMapping("/{id}/edit")
	String editForm(@CurrentUserId long userId, @PathVariable long id, Model model) {
		return showForm(userId, id, ApplicationForm.of(applications.get(userId, id)), model);
	}

	/** Never changes the status, even if status fields are posted. */
	@PostMapping("/{id}")
	String update(@CurrentUserId long userId, @PathVariable long id, @Valid @ModelAttribute(FORM) ApplicationForm form,
			BindingResult binding, Model model, RedirectAttributes redirect) {
		if (!binding.hasErrors()) {
			try {
				applications.update(userId, id, form.toUpdateCommand());
				redirect.addFlashAttribute("message", UPDATED);
				return "redirect:/applications/" + id;
			}
			catch (ConflictException | BadRequestException ex) {
				reject(binding, ex);
			}
		}
		// Re-check ownership so another user's id is a 404 even when the form is invalid.
		applications.get(userId, id);
		return showForm(userId, id, form, model);
	}

	/** The confirm-guarded button: see {@link HtmxRedirects#withFlash}. */
	@PostMapping("/{id}/delete")
	ResponseEntity<Void> delete(@CurrentUserId long userId, @PathVariable long id, HttpServletRequest request,
			HttpServletResponse response) {
		applications.delete(userId, id);
		return HtmxRedirects.withFlash(request, response, "/applications", DELETED);
	}

	private static long sum(Map<ApplicationStatus, Long> counts) {
		return counts.values().stream().mapToLong(Long::longValue).sum();
	}

	/**
	 * The empty-results message naming the active filters, such as {@code No Rejected applications
	 * match "Pinegrove".} (the template escapes it).
	 */
	static String noMatchMessage(ApplicationSearch search) {
		String statuses = search.statuses()
			.stream()
			.sorted()
			.map(ApplicationStatus::label)
			.collect(Collectors.joining(" or "));
		StringBuilder message = new StringBuilder("No ");
		if (!statuses.isEmpty()) {
			message.append(statuses).append(' ');
		}
		message.append("applications");
		if (search.hasText()) {
			message.append(" match \u201c").append(search.q().strip()).append('\u201d');
		}
		else if (statuses.isEmpty()) {
			message.append(" match these filters");
		}
		return message.append('.').toString();
	}

	/** A duplicate job URL belongs on the {@code jobUrl} field; other rule violations on the form. */
	private static void reject(BindingResult binding, RuntimeException ex) {
		if (JobApplicationService.DUPLICATE_JOB_URL.equals(ex.getMessage())) {
			binding.rejectValue("jobUrl", "jobUrl.duplicate", ex.getMessage());
		}
		else {
			binding.reject("application.invalid", ex.getMessage());
		}
	}

	/** {@code applicationId} is null for the add form, which also shows the starting status fields. */
	private String showForm(long userId, Long applicationId, ApplicationForm form, Model model) {
		model.addAttribute(FORM, form);
		model.addAttribute("applicationId", applicationId);
		model.addAttribute("companies", companies.list(userId));
		model.addAttribute("resumes", resumes.list(userId));
		model.addAttribute("statuses", ApplicationStatus.values());
		model.addAttribute("foundVias", FoundVia.values());
		model.addAttribute("salaryPeriods", SalaryPeriod.values());
		ZoneId zone = users.timezoneOf(userId);
		model.addAttribute("today", LocalDate.ofInstant(clock.instant(), zone).toString());
		return "applications/form";
	}

	/** Builds list URLs that keep the current filters ({@code status}, {@code q}, {@code sort}, size). */
	public record ListLinks(ApplicationSearch search) {

		/** The current filters on another page. */
		public String page(int page) {
			return url(search.statuses(), page);
		}

		/** The current text and sort, filtered to one status ({@code null} means all), from page 1. */
		public String status(ApplicationStatus status) {
			return url(status == null ? Set.of() : Set.of(status), 0);
		}

		/** The page size when it is not the default, so forms and links carry it along; else null. */
		public Integer customSize() {
			return search.size() == ApplicationSearch.DEFAULT_SIZE ? null : search.size();
		}

		private String url(Set<ApplicationStatus> statuses, int page) {
			StringJoiner query = new StringJoiner("&");
			statuses.stream().map(Enum::name).sorted().forEach(name -> query.add("status=" + name));
			if (search.hasText()) {
				query.add("q=" + URLEncoder.encode(search.q(), StandardCharsets.UTF_8));
			}
			query.add("sort=" + search.sort().name());
			if (customSize() != null) {
				query.add("size=" + customSize());
			}
			if (page > 0) {
				query.add("page=" + page);
			}
			return "/applications?" + query;
		}

	}

}
