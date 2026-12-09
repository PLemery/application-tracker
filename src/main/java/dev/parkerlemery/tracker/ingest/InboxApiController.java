package dev.parkerlemery.tracker.ingest;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.CurrentUserId;

/** The email review queue. Another user's email or application is a 404. */
@RestController
@RequestMapping("/api/v1/inbox")
class InboxApiController {

	static final int DEFAULT_HANDLED_LIMIT = 50;

	private final InboxService inbox;

	InboxApiController(InboxService inbox) {
		this.inbox = inbox;
	}

	/**
	 * {@code tab=review} (default): emails waiting for review, oldest first. {@code tab=handled}: handled emails,
	 * most recently processed first, at most {@code limit} (clamped to 1..200). Any other tab is a 400.
	 */
	@GetMapping
	List<InboxItem> list(@CurrentUserId long userId, @RequestParam(defaultValue = "review") String tab,
			@RequestParam(defaultValue = "" + DEFAULT_HANDLED_LIMIT) int limit) {
		return switch (tab) {
			case "review" -> inbox.pending(userId);
			case "handled" -> inbox.handled(userId, limit);
			default -> throw new BadRequestException("Unknown tab: use review or handled");
		};
	}

	@GetMapping("/{id}")
	InboxItem get(@CurrentUserId long userId, @PathVariable long id) {
		return inbox.get(userId, id);
	}

	/**
	 * Links a pending email to an existing application ({@code applicationId}, moving it to {@code status} when
	 * given) or creates a new one ({@code newCompanyName} and {@code newTitle}). 409 if the email was already
	 * handled or the move isn't allowed; 400 if the email is older than the application's latest change.
	 */
	@PostMapping("/{id}/accept")
	InboxItem accept(@CurrentUserId long userId, @PathVariable long id, @Valid @RequestBody AcceptCommand command) {
		return inbox.accept(userId, id, command);
	}

	/** {@code ignoreSender=true} also ignores the sender's future emails that the pipeline can't act on. */
	@PostMapping("/{id}/dismiss")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void dismiss(@CurrentUserId long userId, @PathVariable long id,
			@RequestParam(defaultValue = "false") boolean ignoreSender) {
		inbox.dismiss(userId, id, ignoreSender);
	}

	/** The user's sender rules (learned from dismiss with {@code ignoreSender} and accept with {@code trustSender}). */
	@GetMapping("/sender-rules")
	List<SenderRuleView> senderRules(@CurrentUserId long userId) {
		return inbox.senderRules(userId);
	}

	@DeleteMapping("/sender-rules/{ruleId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void deleteSenderRule(@CurrentUserId long userId, @PathVariable long ruleId) {
		inbox.deleteSenderRule(userId, ruleId);
	}

	/** Sends a linked, ignored or dismissed email back to review. */
	@PostMapping("/{id}/reopen")
	InboxItem reopen(@CurrentUserId long userId, @PathVariable long id) {
		return inbox.reopen(userId, id);
	}

}
