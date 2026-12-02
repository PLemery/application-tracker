package dev.parkerlemery.tracker.interviews;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.applications.JobApplication;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.common.DemoLimits;
import dev.parkerlemery.tracker.common.NotFoundException;

/** Interviews never change an application's status; that stays explicit via the status service. */
@Service
public class InterviewService {

	private final InterviewRepository interviews;

	private final JobApplicationService applications;

	private final DemoLimits demoLimits;

	private final Clock clock;

	InterviewService(InterviewRepository interviews, JobApplicationService applications, DemoLimits demoLimits,
			Clock clock) {
		this.interviews = interviews;
		this.applications = applications;
		this.demoLimits = demoLimits;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<InterviewView> list(long userId, long appId) {
		applications.requireOwned(userId, appId);
		return interviews.findByApplicationIdOrderByScheduledAtAscIdAsc(appId).stream().map(InterviewView::of).toList();
	}

	@Transactional
	public InterviewView create(long userId, long appId, InterviewRequest req) {
		JobApplication application = applications.requireOwned(userId, appId);
		demoLimits.checkText(userId, req.notes(), null);
		demoLimits.requireRoomFor(userId, DemoLimits.Kind.INTERVIEWS);
		Interview interview = new Interview(application.getId(), clock.instant());
		apply(interview, req);
		return InterviewView.of(interviews.saveAndFlush(interview));
	}

	@Transactional
	public InterviewView update(long userId, long interviewId, InterviewRequest req) {
		Interview interview = requireOwned(userId, interviewId);
		demoLimits.checkText(userId, req.notes(), null);
		apply(interview, req);
		interviews.flush();
		return InterviewView.of(interview);
	}

	@Transactional
	public void delete(long userId, long interviewId) {
		interviews.delete(requireOwned(userId, interviewId));
	}

	/** At most {@code limit} (at least 1) interviews at or after {@code from}, soonest first. */
	@Transactional(readOnly = true)
	public List<InterviewView> upcoming(long userId, Instant from, int limit) {
		if (limit < 1) {
			throw new IllegalArgumentException("limit must be at least 1, got " + limit);
		}
		return interviews.findUpcoming(userId, from, Limit.of(limit)).stream().map(InterviewView::of).toList();
	}

	private Interview requireOwned(long userId, long interviewId) {
		return interviews.findOwned(userId, interviewId).orElseThrow(() -> new NotFoundException("Interview"));
	}

	private static void apply(Interview interview, InterviewRequest req) {
		String notes = req.notes() == null || req.notes().isBlank() ? null : req.notes();
		interview.update(req.scheduledAt(), req.type(), notes);
	}

}
