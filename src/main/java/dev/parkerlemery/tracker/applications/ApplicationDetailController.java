package dev.parkerlemery.tracker.applications;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Validator;

import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import dev.parkerlemery.tracker.auth.UserService;
import dev.parkerlemery.tracker.common.ApiExceptionHandler;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.CurrentUserId;
import dev.parkerlemery.tracker.common.FormErrors;
import dev.parkerlemery.tracker.common.HtmxRedirects;
import dev.parkerlemery.tracker.common.HttpUrlValidator;
import dev.parkerlemery.tracker.companies.CompanyService;
import dev.parkerlemery.tracker.companies.ContactService;
import dev.parkerlemery.tracker.ingest.InboxService;
import dev.parkerlemery.tracker.interviews.InterviewService;
import dev.parkerlemery.tracker.interviews.InterviewType;

/**
 * The application detail page and its actions: status changes (htmx swaps the
 * {@code status-panel} fragment; a plain post redirects with a flash), interviews and contacts. The page also
 * lists the emails linked to the application, each a link to its inbox page.
 * <p>
 * Status errors keep their real code (409 stale, disallowed or a lost concurrent save, 400 bad
 * date or status); the {@code htmx-config} meta in {@code layout.html} tells htmx to swap
 * 400/409/422 responses, so the message shows inside the panel. Interview and contact routes
 * check ownership on the path resource (application, company, interview or contact); the hidden
 * {@code applicationId} only builds the redirect, so another user's id just leads to a 404 page.
 */
@Controller
class ApplicationDetailController {

	static final String INVALID_INTERVIEW_TIME = "Enter a date and time";

	static final String UNKNOWN_STATUS = "Choose a status";

	static final String UNDONE = "Change undone";

	static final String CORRECTION_UNCHANGED = "That's already the status. To fix only the date, pick the status it "
			+ "really was.";

	static final String INTERVIEW_ADDED = "Interview added";

	static final String INTERVIEW_DELETED = "Interview deleted";

	static final String CONTACT_ADDED = "Contact added";

	static final String CONTACT_DELETED = "Contact deleted";

	private static final String PANEL = "applications/detail :: status-panel";

	private static final HttpUrlValidator HTTP_URL = new HttpUrlValidator();

	private final JobApplicationService applications;

	private final ApplicationStatusService statuses;

	private final InterviewService interviews;

	private final CompanyService companies;

	private final ContactService contacts;

	private final InboxService inbox;

	private final UserService users;

	private final Validator validator;

	private final Clock clock;

	ApplicationDetailController(JobApplicationService applications, ApplicationStatusService statuses,
			InterviewService interviews, CompanyService companies, ContactService contacts, InboxService inbox,
			UserService users, Validator validator, Clock clock) {
		this.applications = applications;
		this.statuses = statuses;
		this.interviews = interviews;
		this.companies = companies;
		this.contacts = contacts;
		this.inbox = inbox;
		this.users = users;
		this.validator = validator;
		this.clock = clock;
	}

	@GetMapping("/applications/{id}")
	String detail(@CurrentUserId long userId, @PathVariable long id, Model model) {
		return showDetail(userId, id, new InterviewForm(), new ContactForm(), model);
	}

	/** A manual move; {@code expectedStatus} is the status the page showed (stale tabs get 409). */
	@PostMapping("/applications/{id}/status")
	String changeStatus(@CurrentUserId long userId, @PathVariable long id,
			@RequestParam(required = false) String status, @RequestParam(required = false) String expectedStatus,
			@RequestParam(required = false) String statusDate, HttpServletRequest request,
			HttpServletResponse response, Model model, RedirectAttributes redirect) {
		return statusAction(userId, id, request, response, model, redirect, true, () -> {
			ApplicationStatus to = parseStatus(status);
			ApplicationStatus expected = expectedStatus == null ? null : parseStatus(expectedStatus);
			Instant at = StatusDates.toInstant(statusDate, users.timezoneOf(userId), clock);
			statuses.changeStatus(userId, id, to, at, expected);
			return "Status changed to " + to.label();
		});
	}

	@PostMapping("/applications/{id}/status/undo")
	String undo(@CurrentUserId long userId, @PathVariable long id, HttpServletRequest request,
			HttpServletResponse response, Model model, RedirectAttributes redirect) {
		return statusAction(userId, id, request, response, model, redirect, false, () -> {
			statuses.undoLastChange(userId, id);
			return UNDONE;
		});
	}

	/** Ruling R11: no {@code expectedStatus}; a correction asserts the true status whatever it is now. */
	@PostMapping("/applications/{id}/status/correct")
	String correct(@CurrentUserId long userId, @PathVariable long id, @RequestParam(required = false) String status,
			@RequestParam(required = false) String statusDate, HttpServletRequest request,
			HttpServletResponse response, Model model, RedirectAttributes redirect) {
		return statusAction(userId, id, request, response, model, redirect, true, () -> {
			ApplicationStatus to = parseStatus(status);
			Instant at = StatusDates.toInstant(statusDate, users.timezoneOf(userId), clock);
			// The select defaults to the current status; submitting it untouched is not a move.
			if (applications.get(userId, id).status() == to) {
				throw new BadRequestException(CORRECTION_UNCHANGED);
			}
			statuses.correctStatus(userId, id, to, at);
			return "Status corrected to " + to.label();
		});
	}

	/** A blank or unparseable time is a field error on {@code scheduledAt}; the page re-renders (200). */
	@PostMapping("/applications/{id}/interviews")
	String addInterview(@CurrentUserId long userId, @PathVariable long id,
			@ModelAttribute("interviewForm") InterviewForm form, BindingResult binding, Model model,
			RedirectAttributes redirect) {
		applications.get(userId, id);
		Instant at = form.scheduledAtIn(users.timezoneOf(userId));
		if (at == null && !binding.hasFieldErrors("scheduledAt")) {
			binding.rejectValue("scheduledAt", "scheduledAt.invalid", INVALID_INTERVIEW_TIME);
		}
		var interview = form.toRequest(at);
		FormErrors.reject(validator.validate(interview), binding);
		if (binding.hasErrors()) {
			return showDetail(userId, id, form, new ContactForm(), model);
		}
		try {
			interviews.create(userId, id, interview);
		}
		catch (BadRequestException ex) {
			// The demo's notes cap: keep what was typed and show it on the field.
			binding.rejectValue("notes", "notes.tooLong", ex.getMessage());
			return showDetail(userId, id, form, new ContactForm(), model);
		}
		catch (ConflictException ex) {
			// The demo's interview cap.
			redirect.addFlashAttribute("error", ex.getMessage());
			return "redirect:/applications/" + id;
		}
		redirect.addFlashAttribute("message", INTERVIEW_ADDED);
		return "redirect:/applications/" + id;
	}

	@PostMapping("/interviews/{interviewId}/delete")
	String deleteInterview(@CurrentUserId long userId, @PathVariable long interviewId,
			@RequestParam long applicationId, RedirectAttributes redirect) {
		interviews.delete(userId, interviewId);
		redirect.addFlashAttribute("message", INTERVIEW_DELETED);
		return "redirect:/applications/" + applicationId;
	}

	@PostMapping("/companies/{companyId}/contacts")
	String addContact(@CurrentUserId long userId, @PathVariable long companyId, @RequestParam long applicationId,
			@ModelAttribute("contactForm") ContactForm form, BindingResult binding, Model model,
			RedirectAttributes redirect) {
		companies.get(userId, companyId);
		var contact = form.toRequest();
		FormErrors.reject(validator.validate(contact), binding);
		if (binding.hasErrors()) {
			return showDetail(userId, applicationId, new InterviewForm(), form, model);
		}
		try {
			contacts.create(userId, companyId, contact);
		}
		catch (ConflictException ex) {
			// The demo's contact cap.
			redirect.addFlashAttribute("error", ex.getMessage());
			return "redirect:/applications/" + applicationId;
		}
		redirect.addFlashAttribute("message", CONTACT_ADDED);
		return "redirect:/applications/" + applicationId;
	}

	@PostMapping("/contacts/{contactId}/delete")
	String deleteContact(@CurrentUserId long userId, @PathVariable long contactId, @RequestParam long applicationId,
			RedirectAttributes redirect) {
		contacts.delete(userId, contactId);
		redirect.addFlashAttribute("message", CONTACT_DELETED);
		return "redirect:/applications/" + applicationId;
	}

	/**
	 * Runs a status action. htmx gets the panel (with the error and its real status code, or a
	 * success note); a plain post is redirected to the page with a flash. A missing or foreign
	 * application is a 404 either way (thrown by the action or by re-reading the application).
	 */
	private String statusAction(long userId, long id, HttpServletRequest request, HttpServletResponse response,
			Model model, RedirectAttributes redirect, boolean offerUndo, Supplier<String> action) {
		String message = null;
		String error = null;
		HttpStatus status = HttpStatus.OK;
		try {
			message = action.get();
		}
		catch (ConflictException ex) {
			error = ex.getMessage();
			status = HttpStatus.CONFLICT;
		}
		catch (BadRequestException ex) {
			error = ex.getMessage();
			status = HttpStatus.BAD_REQUEST;
		}
		catch (ObjectOptimisticLockingFailureException ex) {
			// Two changes at the same instant: both passed the expectedStatus check, this one lost.
			error = ApiExceptionHandler.OPTIMISTIC_LOCK_DETAIL;
			status = HttpStatus.CONFLICT;
		}
		if (!HtmxRedirects.isHtmx(request)) {
			applications.get(userId, id);
			redirect.addFlashAttribute(error == null ? "message" : "error", error == null ? message : error);
			return "redirect:/applications/" + id;
		}
		addPanelModel(userId, id, model);
		model.addAttribute("panelMessage", message);
		model.addAttribute("panelError", error);
		// After a move or a correction, offer Undo beside the confirmation (not after an undo itself).
		model.addAttribute("panelUndo", error == null && offerUndo);
		model.addAttribute("oobBadge", true);
		response.setStatus(status.value());
		return PANEL;
	}

	private String showDetail(long userId, long id, InterviewForm interviewForm, ContactForm contactForm,
			Model model) {
		ApplicationDetails job = addPanelModel(userId, id, model);
		model.addAttribute("jobLink", job.jobUrl() != null && HTTP_URL.isValid(job.jobUrl(), null) ? job.jobUrl()
				: null);
		model.addAttribute("interviews", interviews.list(userId, id));
		model.addAttribute("contacts", contacts.list(userId, job.companyId()));
		model.addAttribute("emails", inbox.forApplication(userId, id));
		model.addAttribute("interviewTypes", InterviewType.values());
		model.addAttribute("interviewForm", interviewForm);
		model.addAttribute("contactForm", contactForm);
		return "applications/detail";
	}

	/** Everything the {@code status-panel} fragment needs. Not "application": Thymeleaf reserves it. */
	private ApplicationDetails addPanelModel(long userId, long id, Model model) {
		ApplicationDetails job = applications.get(userId, id);
		List<StatusChangeView> history = statuses.history(userId, id);
		model.addAttribute("job", job);
		model.addAttribute("transitions", StatusTransitions.allowedFrom(job.status()));
		// Every status; the select defaults to the current one (th:selected in the template).
		model.addAttribute("corrections", ApplicationStatus.values());
		model.addAttribute("timeline", history.reversed());
		model.addAttribute("undoableId", undoableId(history));
		model.addAttribute("today", LocalDate.ofInstant(clock.instant(), users.timezoneOf(userId)).toString());
		return job;
	}

	/**
	 * The row {@link ApplicationStatusService#undoLastChange} would revert: the newest effective row
	 * (not an undo, not reverted), unless it is the creation row.
	 */
	static Long undoableId(List<StatusChangeView> oldestFirst) {
		for (StatusChangeView row : oldestFirst.reversed()) {
			if (!row.undo() && row.revertedById() == null) {
				return row.oldStatus() == null ? null : row.id();
			}
		}
		return null;
	}

	private static ApplicationStatus parseStatus(String value) {
		if (value != null) {
			for (ApplicationStatus s : ApplicationStatus.values()) {
				if (s.name().equals(value)) {
					return s;
				}
			}
		}
		throw new BadRequestException(UNKNOWN_STATUS);
	}

}
