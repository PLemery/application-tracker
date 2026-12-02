package dev.parkerlemery.tracker.common;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Size caps for the public demo account ({@code users.is_demo}), so anyone signed in to it can't
 * fill the shared free database. The services check them, so the API and the pages both get them;
 * real accounts are never limited here. The checks count before inserting, so two concurrent
 * creates can overshoot a cap by one, which is harmless at these sizes.
 */
@Service
public class DemoLimits {

	public static final String LIMIT_REACHED = "Demo limit reached. The demo resets every few hours.";

	public static final int MAX_APPLICATIONS = 100;

	public static final int MAX_COMPANIES = 100;

	public static final int MAX_CONTACTS = 50;

	public static final int MAX_INTERVIEWS = 50;

	public static final int MAX_RESUMES = 10;

	public static final int MAX_DESCRIPTION_CHARS = 5_000;

	public static final int MAX_NOTES_CHARS = 2_000;

	static final String DESCRIPTION_TOO_LONG = "The demo saves job descriptions up to 5,000 characters. "
			+ "Shorten it and try again.";

	static final String NOTES_TOO_LONG = "The demo saves notes up to 2,000 characters. Shorten them and try again.";

	/** What a cap counts; each query is scoped to one user. */
	public enum Kind {

		APPLICATIONS(MAX_APPLICATIONS, "SELECT count(*) FROM applications WHERE user_id = :userId"),

		COMPANIES(MAX_COMPANIES, "SELECT count(*) FROM companies WHERE user_id = :userId"),

		CONTACTS(MAX_CONTACTS, """
				SELECT count(*) FROM contacts c JOIN companies co ON co.id = c.company_id
				 WHERE co.user_id = :userId"""),

		INTERVIEWS(MAX_INTERVIEWS, """
				SELECT count(*) FROM interviews i JOIN applications a ON a.id = i.application_id
				 WHERE a.user_id = :userId"""),

		RESUMES(MAX_RESUMES, "SELECT count(*) FROM resumes WHERE user_id = :userId");

		private final int max;

		private final String countSql;

		Kind(int max, String countSql) {
			this.max = max;
			this.countSql = countSql;
		}

	}

	private final JdbcClient jdbc;

	DemoLimits(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Throws a 409 {@link ConflictException} when a demo user already has the maximum of {@code kind}. */
	public void requireRoomFor(long userId, Kind kind) {
		if (!isDemo(userId)) {
			return;
		}
		long count = jdbc.sql(kind.countSql).param("userId", userId).query(Long.class).single();
		if (count >= kind.max) {
			throw new ConflictException(LIMIT_REACHED);
		}
	}

	/** Throws a 400 {@link BadRequestException} when a demo user's free text is over the demo caps. */
	public void checkText(long userId, String notes, String descriptionSnapshot) {
		boolean longNotes = notes != null && notes.length() > MAX_NOTES_CHARS;
		boolean longDescription = descriptionSnapshot != null && descriptionSnapshot.length() > MAX_DESCRIPTION_CHARS;
		if ((longNotes || longDescription) && isDemo(userId)) {
			throw new BadRequestException(longDescription ? DESCRIPTION_TOO_LONG : NOTES_TOO_LONG);
		}
	}

	private boolean isDemo(long userId) {
		return jdbc.sql("SELECT is_demo FROM users WHERE id = :userId")
			.param("userId", userId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

}
