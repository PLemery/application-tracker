package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.ServerSetupTest;

import dev.parkerlemery.tracker.applications.ApplicationDetails;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.auth.UserService;
import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.support.MailIntegrationTest;
import dev.parkerlemery.tracker.support.TestUsers;
import jakarta.mail.Flags;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/** The {@code email-check} job against a GreenMail IMAP server and the real database. */
@MailIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class EmailCheckJobTest {

	@RegisterExtension
	static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.IMAP).withPerMethodLifecycle(true);

	@Autowired
	EmailCheckJob job;

	@Autowired
	EmailSource source;

	@Autowired
	MailSyncStateRepository syncState;

	@Autowired
	InboundEmailRepository emails;

	@Autowired
	EmailProcessor processor;

	@Autowired
	UserService userService;

	@Autowired
	AppProperties properties;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestUsers testUsers;

	@MockitoSpyBean
	JobApplicationService applications;

	private MailFolder jobApps;

	private long owner;

	@BeforeEach
	void setUp() throws Exception {
		GreenMailUser user = greenMail.setUser(MailIntegrationTest.OWNER_EMAIL, MailIntegrationTest.OWNER_EMAIL,
				MailIntegrationTest.PASSWORD);
		jobApps = greenMail.getManagers().getImapHostManager().createMailbox(user, "job-apps");
		syncState.reset(source.sourceKey());
		owner = userService.findByEmail(MailIntegrationTest.OWNER_EMAIL)
			.map(u -> u.getId())
			.orElseGet(() -> userService.register(MailIntegrationTest.OWNER_EMAIL, TestUsers.PASSWORD, null).getId());
		// The owner is shared by every test in this context: start each test with no mail or applications.
		jdbc.sql("DELETE FROM inbound_emails WHERE user_id = ?").param(owner).update();
		jdbc.sql("DELETE FROM applications WHERE user_id = ?").param(owner).update();
		jdbc.sql("DELETE FROM companies WHERE user_id = ?").param(owner).update();
	}

	@Test
	void newConfirmationCreatesApplication() throws Exception {
		deliver("linkedin-easy-apply-sent.eml");

		int items = job.run();

		assertThat(items).isEqualTo(2); // one fetched, one processed
		assertThat(emailStates()).containsExactly(InboundEmailState.AUTO_APPLIED);
		assertThat(companies()).containsExactly("Fernway");
		assertThat(appStatuses()).containsExactly(ApplicationStatus.APPLIED);
	}

	@Test
	void backfillOutOfUidOrderEndsWithCorrectHistory() throws Exception {
		// The rejection arrives in the folder first (lower UID); the confirmation was sent a week earlier.
		deliver("lever-rejection.eml");
		Instant rejectionSent = Instant.parse("2026-12-04T20:09:41Z");
		Instant confirmationSent = rejectionSent.minus(Duration.ofDays(7));
		deliver("lever-confirmation.eml", m -> setSentDate(m, confirmationSent));
		EmailCheckJob oneAtATime = jobWithFetchBatch(1);

		int first = oneAtATime.run();

		// Only the rejection was fetched, and the fetch was not complete, so nothing was processed.
		assertThat(first).isEqualTo(1);
		assertThat(emailStates()).containsExactly(InboundEmailState.RECEIVED);
		assertThat(appStatuses()).isEmpty();

		int second = oneAtATime.run();

		// The confirmation completes the fetch; both are processed oldest first.
		assertThat(second).isEqualTo(1 + 2);
		assertThat(appStatuses()).containsExactly(ApplicationStatus.REJECTED);
		assertThat(history()).containsExactly(new HistoryRow(null, "APPLIED", confirmationSent),
				new HistoryRow("APPLIED", "REJECTED", rejectionSent));
		assertThat(emailStates()).containsOnly(InboundEmailState.AUTO_APPLIED);

		assertThat(oneAtATime.run()).isZero();
	}

	@Test
	void fetchNotCompleteMeansNoProcessing() throws Exception {
		deliver("linkedin-easy-apply-sent.eml");
		deliver("lever-confirmation.eml");

		int items = jobWithFetchBatch(1).run();

		assertThat(items).isEqualTo(1);
		assertThat(emailStates()).containsExactly(InboundEmailState.RECEIVED);
		assertThat(appStatuses()).isEmpty();
		assertThat(syncState.load(source.sourceKey())).hasValueSatisfying(c -> assertThat(c.lastUid()).isPositive());
	}

	@Test
	void runningTwiceProcessesNothingNew() throws Exception {
		deliver("linkedin-easy-apply-sent.eml");
		assertThat(job.run()).isEqualTo(2);
		List<HistoryRow> historyAfterFirst = history();

		int again = job.run();

		assertThat(again).isZero();
		assertThat(history()).isEqualTo(historyAfterFirst).hasSize(1);
		assertThat(emailStates()).containsExactly(InboundEmailState.AUTO_APPLIED);
	}

	/**
	 * The poison email fails inside {@code process()} after {@code createFromEmail} has returned (so the
	 * application, its company and its history row were written): the whole {@code process()} transaction rolls
	 * back, the job sends the email to review through {@code markFailed}, and the next email is still processed.
	 */
	@Test
	void poisonEmailGoesToReviewAndOthersStillProcess() throws Exception {
		ApplicationDetails poisoned = mock(ApplicationDetails.class);
		when(poisoned.id()).thenThrow(new IllegalStateException("boom"));
		doAnswer(invocation -> {
			invocation.callRealMethod();
			return poisoned;
		}).when(applications).createFromEmail(anyLong(), argThat(cmd -> "Fernway".equals(cmd.companyName())),
				anyLong());
		deliver("linkedin-easy-apply-sent.eml"); // Fernway, sent first: processed first
		deliver("lever-confirmation.eml"); // Brightpath Labs

		int items = job.run();

		assertThat(items).isEqualTo(2 + 2);
		InboundEmail poison = email("Parker, your application was sent to Fernway");
		assertThat(poison.getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(poison.getNote()).isEqualTo("Couldn't process automatically: boom");
		assertThat(poison.getApplicationId()).isNull();
		assertThat(poison.getDetectedStatus()).isNull();
		// Nothing the failed attempt wrote is left behind.
		assertThat(companies()).containsExactly("Brightpath Labs");
		assertThat(jdbc.sql("SELECT count(*) FROM status_history WHERE inbound_email_id = ?")
			.param(poison.getId())
			.query(Long.class)
			.single()).isZero();
		InboundEmail good = email("Thank you for your application to Brightpath Labs");
		assertThat(good.getState()).isEqualTo(InboundEmailState.AUTO_APPLIED);
		assertThat(appStatuses()).containsExactly(ApplicationStatus.APPLIED);
	}

	/** An exception message can quote the email, so the log and the note get only its first 200 chars. */
	@Test
	void failureMessageIsTruncatedInTheLogAndTheNote(CapturedOutput output) throws Exception {
		String message = "boom " + "x".repeat(300) + " QUOTED-EMAIL-TAIL";
		ApplicationDetails poisoned = mock(ApplicationDetails.class);
		when(poisoned.id()).thenThrow(new IllegalStateException(message));
		doAnswer(invocation -> {
			invocation.callRealMethod();
			return poisoned;
		}).when(applications).createFromEmail(anyLong(), argThat(cmd -> "Fernway".equals(cmd.companyName())),
				anyLong());
		deliver("linkedin-easy-apply-sent.eml");

		job.run();

		InboundEmail poison = email("Parker, your application was sent to Fernway");
		assertThat(poison.getNote()).isEqualTo("Couldn't process automatically: " + message.substring(0, 200));
		assertThat(output).contains("IllegalStateException").contains(message.substring(0, 200))
			.doesNotContain("QUOTED-EMAIL-TAIL");
	}

	@Test
	void emptyLabelFetchesNothingAndProcessesNothing() {
		assertThat(job.run()).isZero();

		assertThat(emailStates()).isEmpty();
		assertThat(syncState.load(source.sourceKey())).hasValueSatisfying(c -> assertThat(c.lastUid()).isZero());
	}

	@Test
	void unparseableMessagesAreCountedAndAWholeFailedBatchIsLoggedAsAnError(CapturedOutput output) {
		EmailSource allUnreadable = new FixedSource(
				new FetchResult(List.of(), new SyncCursor(7, 3), true, 3));
		EmailCheckJob withUnreadable = new EmailCheckJob(allUnreadable, syncState, emails, processor, owner(),
				properties.mail(), transactionManager, clock);

		int items = withUnreadable.run();

		assertThat(items).isEqualTo(3);
		assertThat(syncState.load(allUnreadable.sourceKey())).contains(new SyncCursor(7, 3));
		assertThat(output).containsPattern("ERROR .*All 3 messages in the batch could not be read");
		syncState.reset(allUnreadable.sourceKey());
	}

	/** Ruling M2-R18: an unreadable message reaches review as a placeholder, stored once. */
	@Test
	void unreadableMessageIsStoredForReviewOnce() {
		EmailMessage placeholder = new EmailMessage("<unreadable-uid-9@imap>", "jobs@acme.example", "Acme",
				"Your application", Instant.parse("2026-12-01T10:00:00Z"), "", false);
		EmailSource unreadable = new FixedSource(
				new FetchResult(List.of(), new SyncCursor(7, 9), true, 1, List.of(placeholder)));
		EmailCheckJob withUnreadable = new EmailCheckJob(unreadable, syncState, emails, processor, owner(),
				properties.mail(), transactionManager, clock);

		withUnreadable.run();
		withUnreadable.run();

		assertThat(emailStates()).containsExactly(InboundEmailState.PENDING_REVIEW);
		InboundEmail e = email("Your application");
		assertThat(e.getNote()).isEqualTo("Couldn't read this email");
		assertThat(e.getMessageId()).isEqualTo("<unreadable-uid-9@imap>");
		assertThat(e.getFromAddress()).isEqualTo("jobs@acme.example");
		assertThat(e.getProcessedAt()).isNotNull();
		syncState.reset(unreadable.sourceKey());
	}

	@Test
	void missingOwnerFailsTheRun() {
		EmailCheckJob noOwner = new EmailCheckJob(source, syncState, emails, processor,
				new MailOwner(userService, "nobody@test.local"), properties.mail(), transactionManager, clock);

		assertThatThrownBy(noOwner::run).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("nobody@test.local");
	}

	@Test
	void demoOwnerFailsTheRun() {
		String demo = testUsers.createDemo().email();
		EmailCheckJob demoOwner = new EmailCheckJob(source, syncState, emails, processor,
				new MailOwner(userService, demo), properties.mail(), transactionManager, clock);

		assertThatThrownBy(demoOwner::run).isInstanceOf(IllegalStateException.class).hasMessageContaining("demo");
	}

	private EmailCheckJob jobWithFetchBatch(int fetchBatch) {
		AppProperties.Mail m = properties.mail();
		AppProperties.Mail copy = new AppProperties.Mail(m.enabled(), m.host(), m.port(), m.ssl(), m.username(),
				m.password(), m.folder(), m.since(), fetchBatch, m.processBatch());
		return new EmailCheckJob(source, syncState, emails, processor, owner(), copy, transactionManager, clock);
	}

	private MailOwner owner() {
		return new MailOwner(userService, MailIntegrationTest.OWNER_EMAIL);
	}

	private void deliver(String fixture) throws Exception {
		deliver(fixture, m -> {
		});
	}

	private void deliver(String fixture, Consumer<MimeMessage> edit) throws Exception {
		try (InputStream in = getClass().getResourceAsStream("/emails/" + fixture)) {
			MimeMessage m = new MimeMessage(Session.getInstance(new Properties()), in);
			edit.accept(m);
			jobApps.appendMessage(m, new Flags(), Date.from(clock.instant()));
		}
	}

	private static void setSentDate(MimeMessage m, Instant sent) {
		try {
			m.setSentDate(Date.from(sent));
		}
		catch (jakarta.mail.MessagingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private List<InboundEmailState> emailStates() {
		return jdbc.sql("SELECT state FROM inbound_emails WHERE user_id = ? ORDER BY id")
			.param(owner)
			.query((rs, i) -> InboundEmailState.valueOf(rs.getString(1)))
			.list();
	}

	private InboundEmail email(String subject) {
		long id = jdbc.sql("SELECT id FROM inbound_emails WHERE user_id = ? AND subject = ?")
			.params(owner, subject)
			.query(Long.class)
			.single();
		return emails.findByIdAndUserId(id, owner).orElseThrow();
	}

	private List<String> companies() {
		return jdbc.sql("SELECT name FROM companies WHERE user_id = ? ORDER BY id").param(owner).query(String.class).list();
	}

	private List<ApplicationStatus> appStatuses() {
		return jdbc.sql("SELECT status FROM applications WHERE user_id = ? ORDER BY id")
			.param(owner)
			.query((rs, i) -> ApplicationStatus.valueOf(rs.getString(1)))
			.list();
	}

	private List<HistoryRow> history() {
		return jdbc.sql("""
				SELECT h.old_status, h.new_status, h.occurred_at
				  FROM status_history h JOIN applications a ON a.id = h.application_id
				 WHERE a.user_id = ?
				 ORDER BY h.id""")
			.param(owner)
			.query((rs, i) -> new HistoryRow(rs.getString(1), rs.getString(2),
					rs.getTimestamp(3).toInstant()))
			.list();
	}

	private record HistoryRow(String from, String to, Instant at) {
	}

	/** Returns one fixed batch. */
	private record FixedSource(FetchResult result) implements EmailSource {

		@Override
		public FetchResult fetch(SyncCursor cursor, LocalDate since, int limit) {
			return result;
		}

		@Override
		public String sourceKey() {
			return "fixed:unreadable";
		}

	}

}
