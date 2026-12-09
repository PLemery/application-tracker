package dev.parkerlemery.tracker.ingest;

import java.util.List;
import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.StatusChangeView;
import dev.parkerlemery.tracker.common.ApiExceptionHandler;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.CurrentUserId;
import dev.parkerlemery.tracker.common.HtmxRedirects;

/**
 * The inbox pages: emails waiting for review ({@code ?tab=review}, the default) and handled ones
 * ({@code ?tab=handled}), one email's page, and the accept, dismiss and reopen actions.
 * <p>
 * With htmx an action swaps the email's {@code <article>} for a one-line result (and updates the nav count out of
 * band); an error re-renders the email with the message and its real code (400/409, which htmx swaps). Without htmx
 * every action redirects to {@code /inbox} with a flash. Another user's email or application is a 404 page.
 */
@Controller
@RequestMapping("/inbox")
class InboxPageController {

	static final String DISMISSED = "Email dismissed.";

	static final String REOPENED = "Moved back to review.";

	static final String RULE_REMOVED = "Sender rule removed.";

	static final String UNKNOWN_APPLICATION = "Choose an application";

	static final String UNKNOWN_STATUS = "Choose a status";

	static final String TOO_LONG = "Company and title can be at most 200 characters";

	private static final int MAX_NAME = 200;

	private static final String ITEM = "inbox/item :: item";

	private static final String RESULT = "inbox/item :: result";

	private static final String RULE_REMOVED_FRAGMENT = "inbox/list :: sender-rule-removed";

	private final InboxService inbox;

	private final ApplicationStatusService statuses;

	InboxPageController(InboxService inbox, ApplicationStatusService statuses) {
		this.inbox = inbox;
		this.statuses = statuses;
	}

	/** Any tab but {@code handled} shows the review queue. */
	@GetMapping
	String list(@CurrentUserId long userId, @RequestParam(defaultValue = "review") String tab, Model model) {
		boolean handled = "handled".equals(tab);
		model.addAttribute("tab", handled ? "handled" : "review");
		model.addAttribute("items", handled ? inbox.handled(userId, InboxApiController.DEFAULT_HANDLED_LIMIT)
				: inbox.pending(userId));
		model.addAttribute("senderRules", handled ? inbox.senderRules(userId) : List.of());
		addFormModel(userId, model, !handled);
		return "inbox/list";
	}

	@GetMapping("/{id}")
	String item(@CurrentUserId long userId, @PathVariable long id, Model model) {
		InboxItem item = inbox.get(userId, id);
		model.addAttribute("item", item);
		model.addAttribute("itemPage", true);
		addFormModel(userId, model, item.state() == InboundEmailState.PENDING_REVIEW);
		return "inbox/item";
	}

	/**
	 * One of two forms: an existing {@code applicationId} (blank status = link only), or {@code newCompanyName} and
	 * {@code newTitle} for a new application. The service decides which and rejects a mix.
	 */
	@PostMapping("/{id}/accept")
	String accept(@CurrentUserId long userId, @PathVariable long id,
			@RequestParam(required = false) String applicationId, @RequestParam(required = false) String status,
			@RequestParam(required = false) String newCompanyName, @RequestParam(required = false) String newTitle,
			@RequestParam(defaultValue = "false") boolean trustSender, HttpServletRequest request,
			HttpServletResponse response, Model model, RedirectAttributes redirect) {
		return action(userId, id, request, response, model, redirect, () -> {
			AcceptCommand cmd = new AcceptCommand(parseId(applicationId), parseStatus(status),
					checkLength(newCompanyName), checkLength(newTitle), trustSender);
			InboxItem item = inbox.accept(userId, id, cmd);
			return outcome(userId, item, cmd);
		});
	}

	/** A checked "Always ignore emails from …" box ({@code ignoreSender}) also saves an ignore rule. */
	@PostMapping("/{id}/dismiss")
	String dismiss(@CurrentUserId long userId, @PathVariable long id,
			@RequestParam(defaultValue = "false") boolean ignoreSender, HttpServletRequest request,
			HttpServletResponse response, Model model, RedirectAttributes redirect) {
		return action(userId, id, request, response, model, redirect, () -> {
			inbox.dismiss(userId, id, ignoreSender);
			return new Result(id, DISMISSED, null, false);
		});
	}

	@PostMapping("/{id}/reopen")
	String reopen(@CurrentUserId long userId, @PathVariable long id, HttpServletRequest request,
			HttpServletResponse response, Model model, RedirectAttributes redirect) {
		return action(userId, id, request, response, model, redirect, () -> {
			inbox.reopen(userId, id);
			return new Result(id, REOPENED, null, false);
		});
	}

	/**
	 * Removes one of the user's sender rules (another user's is a 404 page). With htmx the rule's row is swapped for
	 * nothing; without, a redirect to the handled tab with a flash.
	 */
	@PostMapping("/sender-rules/{ruleId}/delete")
	String deleteSenderRule(@CurrentUserId long userId, @PathVariable long ruleId, HttpServletRequest request,
			RedirectAttributes redirect) {
		inbox.deleteSenderRule(userId, ruleId);
		if (HtmxRedirects.isHtmx(request)) {
			return RULE_REMOVED_FRAGMENT;
		}
		redirect.addFlashAttribute("message", RULE_REMOVED);
		return "redirect:/inbox?tab=handled";
	}

	/**
	 * Runs an action. A 404 (thrown by the action) propagates to the error page. Other failures become a message:
	 * htmx gets the email re-rendered with it, a plain post an error flash.
	 */
	private String action(long userId, long id, HttpServletRequest request, HttpServletResponse response,
			Model model, RedirectAttributes redirect, Supplier<Result> action) {
		Result result = null;
		String error;
		HttpStatus status;
		try {
			result = action.get();
			error = null;
			status = HttpStatus.OK;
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
			error = ApiExceptionHandler.OPTIMISTIC_LOCK_DETAIL;
			status = HttpStatus.CONFLICT;
		}
		if (!HtmxRedirects.isHtmx(request)) {
			redirect.addFlashAttribute(error == null ? "message" : "error", error == null ? result.message() : error);
			return "redirect:/inbox";
		}
		// NavAdvice counted before the action ran.
		model.addAttribute("pendingInboxCount", inbox.pendingCount(userId));
		model.addAttribute("oobCount", true);
		response.setStatus(status.value());
		if (error == null) {
			model.addAttribute("result", result);
			return RESULT;
		}
		InboxItem item = inbox.get(userId, id);
		model.addAttribute("item", item);
		model.addAttribute("itemError", error);
		addFormModel(userId, model, item.state() == InboundEmailState.PENDING_REVIEW);
		return ITEM;
	}

	/** The one-line result of an accept, read from what the service did. */
	private Result outcome(long userId, InboxItem item, AcceptCommand cmd) {
		Long appId = item.applicationId();
		String label = item.applicationLabel();
		if (appId == null) {
			// The application was deleted in between; the email is still accepted.
			return new Result(item.id(), "Email accepted.", null, false);
		}
		if (cmd.applicationId() == null) {
			return new Result(item.id(), "Created " + label + ".", appId, false);
		}
		// Undo is offered only when undo would revert this email's own move.
		StatusChangeView newest = newestEffective(statuses.history(userId, appId));
		if (newest != null && newest.oldStatus() != null && Long.valueOf(item.id()).equals(newest.inboundEmailId())) {
			return new Result(item.id(), "Moved " + label + " to " + newest.newStatus().label() + ".", appId, true);
		}
		return new Result(item.id(), "Linked to " + label + ".", appId, false);
	}

	/** The row {@code undoLastChange} would revert (newest not an undo and not reverted), or null. */
	private static StatusChangeView newestEffective(List<StatusChangeView> oldestFirst) {
		for (StatusChangeView row : oldestFirst.reversed()) {
			if (!row.undo() && row.revertedById() == null) {
				return row;
			}
		}
		return null;
	}

	private void addFormModel(long userId, Model model, boolean forms) {
		model.addAttribute("options", forms ? inbox.applicationOptions(userId) : List.of());
		model.addAttribute("statuses", ApplicationStatus.values());
	}

	private static Long parseId(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			return Long.valueOf(value.strip());
		}
		catch (NumberFormatException ex) {
			throw new BadRequestException(UNKNOWN_APPLICATION);
		}
	}

	private static ApplicationStatus parseStatus(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		for (ApplicationStatus s : ApplicationStatus.values()) {
			if (s.name().equals(value)) {
				return s;
			}
		}
		throw new BadRequestException(UNKNOWN_STATUS);
	}

	private static String checkLength(String value) {
		if (value != null && value.strip().length() > MAX_NAME) {
			throw new BadRequestException(TOO_LONG);
		}
		return value;
	}

	/** What the page says after an action; {@code undo} offers the application's Undo. */
	record Result(long emailId, String message, Long applicationId, boolean undo) {
	}

}
