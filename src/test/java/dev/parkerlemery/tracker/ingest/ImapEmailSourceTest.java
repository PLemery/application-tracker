package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Properties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.icegreen.greenmail.imap.ImapHostManager;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.ServerSetupTest;

import dev.parkerlemery.tracker.common.AppProperties;
import jakarta.mail.Flags;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

/** Reads a GreenMail IMAP server directly, with no Spring context. */
class ImapEmailSourceTest {

	private static final String LOGIN = "parker@example.com";

	private static final String PASSWORD = "app-password";

	private static final String FOLDER = "job-apps";

	private static final LocalDate SINCE = LocalDate.parse("2026-06-01");

	private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");

	@RegisterExtension
	static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.IMAP);

	private GreenMailUser user;

	private MailFolder jobApps;

	private ImapEmailSource source;

	@BeforeEach
	void setUp() throws Exception {
		user = greenMail.setUser(LOGIN, LOGIN, PASSWORD);
		ImapHostManager imap = greenMail.getManagers().getImapHostManager();
		jobApps = imap.createMailbox(user, FOLDER);
		source = source(FOLDER);
	}

	private ImapEmailSource source(String folder) {
		AppProperties.Mail mail = new AppProperties.Mail(true, "127.0.0.1", ServerSetupTest.IMAP.getPort(), false,
				LOGIN, PASSWORD, folder, SINCE, 50, 100);
		return new ImapEmailSource(mail, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	void sourceKeyIsUsernameAndFolder() {
		assertThat(source.sourceKey()).isEqualTo(LOGIN + ":" + FOLDER);
	}

	@Test
	void fetchesOnlyTheConfiguredFolder() throws Exception {
		MailFolder inbox = greenMail.getManagers().getImapHostManager().getInbox(user);
		inbox.appendMessage(message("<inbox@mail>", "Inbox mail"), new Flags(), received("2026-07-01"));
		jobApps.appendMessage(message("<job@mail>", "Job mail"), new Flags(), received("2026-07-01"));

		FetchResult result = source.fetch(SyncCursor.START, SINCE, 10);

		assertThat(result.messages()).extracting(EmailMessage::messageId).containsExactly("<job@mail>");
		assertThat(result.messages().getFirst().subject()).isEqualTo("Job mail");
		assertThat(result.complete()).isTrue();
	}

	@Test
	void returnsMessagesInUidOrderUpToLimitAndResumes() throws Exception {
		for (int i = 1; i <= 5; i++) {
			jobApps.appendMessage(message("<m" + i + "@mail>", "Mail " + i), new Flags(), received("2026-07-0" + i));
		}

		FetchResult first = source.fetch(SyncCursor.START, SINCE, 2);
		FetchResult second = source.fetch(first.next(), SINCE, 2);
		FetchResult third = source.fetch(second.next(), SINCE, 2);

		assertThat(first.messages()).extracting(EmailMessage::messageId).containsExactly("<m1@mail>", "<m2@mail>");
		assertThat(second.messages()).extracting(EmailMessage::messageId).containsExactly("<m3@mail>", "<m4@mail>");
		assertThat(third.messages()).extracting(EmailMessage::messageId).containsExactly("<m5@mail>");
		assertThat(first.complete()).isFalse();
		assertThat(second.complete()).isFalse();
		assertThat(third.complete()).isTrue();
		assertThat(first.next().uidValidity()).isEqualTo(jobApps.getUidValidity());
		assertThat(third.next().lastUid()).isGreaterThan(second.next().lastUid());
	}

	@Test
	void completeWhenExactlyLimitRemainAndNothingNewLeavesTheCursorAlone() throws Exception {
		for (int i = 1; i <= 2; i++) {
			jobApps.appendMessage(message("<m" + i + "@mail>", "Mail " + i), new Flags(), received("2026-07-0" + i));
		}

		FetchResult first = source.fetch(SyncCursor.START, SINCE, 2);
		FetchResult again = source.fetch(first.next(), SINCE, 2);

		assertThat(first.messages()).hasSize(2);
		assertThat(first.complete()).isTrue();
		assertThat(again.messages()).isEmpty();
		assertThat(again.complete()).isTrue();
		assertThat(again.next()).isEqualTo(first.next());
	}

	@Test
	void skipsMessagesBeforeSince() throws Exception {
		jobApps.appendMessage(message("<old@mail>", "Old"), new Flags(), received("2026-05-31"));
		jobApps.appendMessage(message("<new@mail>", "New"), new Flags(), received("2026-06-01"));

		FetchResult result = source.fetch(SyncCursor.START, SINCE, 10);

		assertThat(result.messages()).extracting(EmailMessage::messageId).containsExactly("<new@mail>");
		assertThat(result.complete()).isTrue();
	}

	@Test
	void opensReadOnlySoMessagesStayUnread() throws Exception {
		jobApps.appendMessage(message("<m1@mail>", "Mail"), new Flags(), received("2026-07-01"));

		source.fetch(SyncCursor.START, SINCE, 10);

		assertThat(jobApps.getMessages()).singleElement()
			.satisfies(m -> assertThat(m.getFlags().contains(Flags.Flag.SEEN)).isFalse());
	}

	@Test
	void uidValidityChangeRestartsFromZero() throws Exception {
		for (int i = 1; i <= 3; i++) {
			jobApps.appendMessage(message("<m" + i + "@mail>", "Mail " + i), new Flags(), received("2026-07-0" + i));
		}
		long current = jobApps.getUidValidity();
		SyncCursor stale = new SyncCursor(current + 1, 1_000);

		FetchResult result = source.fetch(stale, SINCE, 10);

		assertThat(result.messages()).extracting(EmailMessage::messageId)
			.containsExactly("<m1@mail>", "<m2@mail>", "<m3@mail>");
		assertThat(result.next().uidValidity()).isEqualTo(current);
	}

	@Test
	void unreadableMessageIsSkippedButTheCursorMovesPastIt() throws Exception {
		jobApps.appendMessage(message("<m1@mail>", "Mail 1"), new Flags(), received("2026-07-01"));
		jobApps.appendMessage(message("<broken@mail>", "Broken"), new Flags(), received("2026-07-02"));
		AppProperties.Mail mail = new AppProperties.Mail(true, "127.0.0.1", ServerSetupTest.IMAP.getPort(), false,
				LOGIN, PASSWORD, FOLDER, SINCE, 50, 100);
		ImapEmailSource failing = new ImapEmailSource(mail, Clock.fixed(NOW, ZoneOffset.UTC), (m, now) -> {
			EmailMessage parsed = MimeMessages.parse(m, now);
			if (parsed.subject().equals("Broken")) {
				throw new IllegalArgumentException("Unreadable email");
			}
			return parsed;
		});

		FetchResult result = failing.fetch(SyncCursor.START, SINCE, 10);

		assertThat(result.messages()).extracting(EmailMessage::messageId).containsExactly("<m1@mail>");
		assertThat(result.next().lastUid()).isEqualTo(jobApps.getMessages().getLast().getUid());
		assertThat(result.complete()).isTrue();
	}

	/** Ruling M2-R18: an unreadable message becomes a placeholder with the headers that could be read. */
	@Test
	void unreadableMessageBecomesAPlaceholderWithItsHeaders() throws Exception {
		jobApps.appendMessage(message("<broken@mail>", "Broken"), new Flags(), received("2026-07-02"));
		MimeMessage noId = message("<gone@mail>", "No id");
		noId.removeHeader("Message-ID");
		jobApps.appendMessage(noId, new Flags(), received("2026-07-03"));
		AppProperties.Mail mail = new AppProperties.Mail(true, "127.0.0.1", ServerSetupTest.IMAP.getPort(), false,
				LOGIN, PASSWORD, FOLDER, SINCE, 50, 100);
		ImapEmailSource failing = new ImapEmailSource(mail, Clock.fixed(NOW, ZoneOffset.UTC), (m, now) -> {
			throw new IllegalArgumentException("Unreadable email");
		});

		FetchResult result = failing.fetch(SyncCursor.START, SINCE, 10);

		assertThat(result.messages()).isEmpty();
		assertThat(result.skipped()).isEqualTo(2);
		assertThat(result.unreadable()).hasSize(2);
		EmailMessage broken = result.unreadable().getFirst();
		assertThat(broken.messageId()).isEqualTo("<broken@mail>");
		assertThat(broken.subject()).isEqualTo("Broken");
		assertThat(broken.fromAddress()).isEqualTo("jobs@acme.example");
		assertThat(broken.fromName()).isEqualTo("Acme Recruiting");
		assertThat(broken.sentAt()).isEqualTo(Instant.parse("2026-07-01T09:00:00Z"));
		assertThat(broken.bodyText()).isEmpty();
		long uid = jobApps.getMessages().getLast().getUid();
		assertThat(result.unreadable().getLast().messageId())
			.isEqualTo("<unreadable-" + result.next().uidValidity() + "-" + uid + "@imap>");
		assertThat(result.unreadable().getLast().subject()).isEqualTo("No id");
	}

	@Test
	void emptyFolderFromStartIsCompleteWithNothingRead() {
		FetchResult result = source.fetch(SyncCursor.START, SINCE, 10);

		assertThat(result.messages()).isEmpty();
		assertThat(result.skipped()).isZero();
		assertThat(result.complete()).isTrue();
		assertThat(result.next().lastUid()).isZero();
	}

	@Test
	void countsSkippedUnreadableMessages() throws Exception {
		jobApps.appendMessage(message("<b1@mail>", "Broken 1"), new Flags(), received("2026-07-01"));
		jobApps.appendMessage(message("<b2@mail>", "Broken 2"), new Flags(), received("2026-07-02"));
		AppProperties.Mail mail = new AppProperties.Mail(true, "127.0.0.1", ServerSetupTest.IMAP.getPort(), false,
				LOGIN, PASSWORD, FOLDER, SINCE, 50, 100);
		ImapEmailSource failing = new ImapEmailSource(mail, Clock.fixed(NOW, ZoneOffset.UTC), (m, now) -> {
			throw new IllegalArgumentException("Unreadable email");
		});

		FetchResult result = failing.fetch(SyncCursor.START, SINCE, 10);

		assertThat(result.messages()).isEmpty();
		assertThat(result.skipped()).isEqualTo(2);
		assertThat(result.next().lastUid()).isEqualTo(jobApps.getMessages().getLast().getUid());
	}

	@Test
	void blankHostOrUsernameFailsWithClearMessage() {
		AppProperties.Mail noHost = new AppProperties.Mail(false, " ", ServerSetupTest.IMAP.getPort(), false, LOGIN,
				PASSWORD, FOLDER, SINCE, 50, 100);
		AppProperties.Mail noUser = new AppProperties.Mail(false, "127.0.0.1", ServerSetupTest.IMAP.getPort(), false,
				null, PASSWORD, FOLDER, SINCE, 50, 100);
		Clock fixed = Clock.fixed(NOW, ZoneOffset.UTC);

		assertThatThrownBy(() -> new ImapEmailSource(noHost, fixed).fetch(SyncCursor.START, SINCE, 10))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("app.mail.host")
			.hasMessageNotContaining(PASSWORD);
		assertThatThrownBy(() -> new ImapEmailSource(noUser, fixed).fetch(SyncCursor.START, SINCE, 10))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("app.mail.username")
			.hasMessageNotContaining(PASSWORD);
	}

	@Test
	void sslSessionChecksTheServerIdentity() {
		assertThat(source.sessionProperties("imaps").getProperty("mail.imaps.ssl.checkserveridentity"))
			.isEqualTo("true");
	}

	@Test
	void missingFolderFailsWithClearMessage() {
		ImapEmailSource missing = source("no-such-label");

		assertThatThrownBy(() -> missing.fetch(SyncCursor.START, SINCE, 10))
			.hasMessageContaining("no-such-label")
			.hasMessageNotContaining(PASSWORD);
	}

	private static MimeMessage message(String messageId, String subject) throws Exception {
		MimeMessage m = new MimeMessage(Session.getInstance(new Properties()));
		m.setHeader("Message-ID", messageId);
		m.setFrom(new InternetAddress("jobs@acme.example", "Acme Recruiting"));
		m.setSubject(subject);
		m.setSentDate(Date.from(Instant.parse("2026-07-01T09:00:00Z")));
		m.setText("We received your application.");
		m.saveChanges();
		m.setHeader("Message-ID", messageId);
		return m;
	}

	private static Date received(String day) {
		return Date.from(LocalDate.parse(day).atTime(12, 0).toInstant(ZoneOffset.UTC));
	}

}
