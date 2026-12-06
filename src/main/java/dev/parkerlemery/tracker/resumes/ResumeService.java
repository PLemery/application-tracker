package dev.parkerlemery.tracker.resumes;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.DemoLimits;
import dev.parkerlemery.tracker.common.NotFoundException;

@Service
public class ResumeService {

	private static final String VIEW_SELECT = """
			SELECT r.id, r.label, r.file_url,
			       (SELECT count(*) FROM applications a
			         WHERE a.resume_id = r.id AND a.user_id = r.user_id) AS application_count
			  FROM resumes r
			 WHERE r.user_id = :userId
			""";

	private final ResumeRepository resumes;

	private final JdbcClient jdbc;

	private final DemoLimits demoLimits;

	private final Clock clock;

	ResumeService(ResumeRepository resumes, JdbcClient jdbc, DemoLimits demoLimits, Clock clock) {
		this.resumes = resumes;
		this.jdbc = jdbc;
		this.demoLimits = demoLimits;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<ResumeView> list(long userId) {
		return jdbc.sql(VIEW_SELECT + " ORDER BY lower(r.label), r.id")
			.param("userId", userId)
			.query(ResumeView.class)
			.list();
	}

	@Transactional
	public ResumeView create(long userId, ResumeRequest req) {
		String label = req.label().strip();
		rejectDuplicate(userId, label, null);
		demoLimits.requireRoomFor(userId, DemoLimits.Kind.RESUMES);
		Resume resume = new Resume(userId, clock.instant());
		resume.update(label, blankToNull(req.fileUrl()));
		saveOrConflict(resume, label);
		return view(userId, resume.getId());
	}

	@Transactional
	public ResumeView update(long userId, long id, ResumeRequest req) {
		Resume resume = requireOwned(userId, id);
		String label = req.label().strip();
		rejectDuplicate(userId, label, resume.getId());
		resume.update(label, blankToNull(req.fileUrl()));
		saveOrConflict(resume, label);
		return view(userId, id);
	}

	@Transactional
	public void delete(long userId, long id) {
		resumes.delete(requireOwned(userId, id));
	}

	/** Read-only ownership check; safe to call inside a caller's transaction. */
	@Transactional(readOnly = true)
	public Resume requireOwned(long userId, long id) {
		return resumes.findByIdAndUserId(id, userId).orElseThrow(() -> new NotFoundException("Resume"));
	}

	private void rejectDuplicate(long userId, String label, Long selfId) {
		resumes.findByUserIdAndLowerLabel(userId, label)
			.filter(existing -> !existing.getId().equals(selfId))
			.ifPresent(existing -> {
				throw duplicateLabel(label);
			});
	}

	private void saveOrConflict(Resume resume, String label) {
		try {
			resumes.saveAndFlush(resume);
		}
		catch (DataIntegrityViolationException ex) {
			// Lost a race with a concurrent insert/rename (resumes_user_label_uq). create/update own
			// their transaction, so the aborted transaction just rolls back.
			throw duplicateLabel(label);
		}
	}

	private ResumeView view(long userId, long id) {
		Optional<ResumeView> view = jdbc.sql(VIEW_SELECT + " AND r.id = :id")
			.param("userId", userId)
			.param("id", id)
			.query(ResumeView.class)
			.optional();
		return view.orElseThrow(() -> new NotFoundException("Resume"));
	}

	private static ConflictException duplicateLabel(String label) {
		return new ConflictException("A resume labeled " + label + " already exists");
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

}
