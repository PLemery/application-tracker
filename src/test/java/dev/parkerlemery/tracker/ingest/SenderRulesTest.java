package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.common.NotFoundException;
import dev.parkerlemery.tracker.support.TestUsers;

/** Sender rules learned from inbox decisions: saved by dismiss and accept, listed, removed, and user-scoped. */
@IntegrationTest
class SenderRulesTest {

	private static final Instant SENT_AT = Instant.parse("2026-11-20T15:30:00Z");

	private static final String ATS = "no-reply@us.greenhouse-mail.io";

	@Autowired
	InboxService inbox;

	@Autowired
	EmailProcessor processor;

	@Autowired
	InboundEmailRepository emails;

	@Autowired
	SenderRuleRepository rules;

	@Autowired
	TestUsers testUsers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Clock clock;

	@Test
	void dismissWithIgnoreSenderCreatesRule() {
		long u = testUsers.create().id();
		long email = pending(u, "Jobs@Lumora.Example", "Lumora Recruiting");
		long plain = pending(u, "other@lumora.example", "Other");

		inbox.dismiss(u, email, true);
		inbox.dismiss(u, plain, false);

		assertThat(inbox.senderRules(u)).singleElement().satisfies(r -> {
			assertThat(r.fromAddress()).isEqualTo("jobs@lumora.example");
			assertThat(r.fromName()).isEqualTo("Lumora Recruiting");
			assertThat(r.action()).isEqualTo(SenderRuleAction.IGNORE);
			assertThat(r.createdAt()).isNotNull();
		});
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.DISMISSED);
		assertThat(rules.find(u, "JOBS@lumora.example", "Lumora Recruiting")).isPresent();
	}

	@Test
	void acceptWithTrustSenderCreatesRule() {
		long u = testUsers.create().id();
		long email = pending(u, ATS, null);

		inbox.accept(u, email, new AcceptCommand(null, null, "Lumora", "Backend Engineer", true));

		assertThat(inbox.senderRules(u)).singleElement().satisfies(r -> {
			assertThat(r.fromAddress()).isEqualTo(ATS);
			assertThat(r.fromName()).isEmpty();
			assertThat(r.action()).isEqualTo(SenderRuleAction.TRUST);
		});
		// The 4-argument shape still means "don't remember the sender".
		long other = pending(u, "jobs@fernway.example", "Fernway");
		inbox.accept(u, other, new AcceptCommand(null, null, "Fernway", "Java Developer"));
		assertThat(inbox.senderRules(u)).hasSize(1);
	}

	@Test
	void savingRuleTwiceReplacesAction() {
		long u = testUsers.create().id();
		long first = pending(u, ATS, "Lumora Hiring Team");
		long second = pending(u, ATS, "Lumora Hiring Team");

		inbox.dismiss(u, first, true);
		inbox.accept(u, second, new AcceptCommand(null, null, "Lumora", "Backend Engineer", true));

		assertThat(inbox.senderRules(u)).singleElement()
			.satisfies(r -> assertThat(r.action()).isEqualTo(SenderRuleAction.TRUST));
	}

	@Test
	void otherUsersRuleIs404AndNeverApplies() {
		long owner = testUsers.create().id();
		long other = testUsers.create().id();
		inbox.dismiss(owner, pending(owner, "news@acme.example", "Acme"), true);
		long ruleId = inbox.senderRules(owner).getFirst().id();

		assertThatThrownBy(() -> inbox.deleteSenderRule(other, ruleId)).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> inbox.deleteSenderRule(owner, 999_999_999L)).isInstanceOf(NotFoundException.class);
		assertThat(inbox.senderRules(other)).isEmpty();
		assertThat(inbox.senderRules(owner)).hasSize(1);

		// The other user's email from the same sender is not ignored by the owner's rule. (Ruling M2-R23 ignores it
		// for having no job evidence, which is a different note.)
		long theirs = received(other, "news@acme.example", "Acme");
		assertThat(processor.process(theirs)).isEqualTo(InboundEmailState.IGNORED);
		assertThat(emails.findById(theirs).orElseThrow().getNote()).isEqualTo("Not about a job");

		inbox.deleteSenderRule(owner, ruleId);
		assertThat(inbox.senderRules(owner)).isEmpty();
	}

	/** sender_rules(from_name) is in a btree unique index too: a hostile display name is capped when parsed. */
	@Test
	void longDisplayNameCanBeSavedAsAnIgnoreRule() {
		long u = testUsers.create().id();
		StringBuilder name = new StringBuilder();
		while (name.length() < 10_000) {
			name.append(UUID.randomUUID().toString().replace("-", ""));
		}
		String eml = ("From: \"" + name + "\" <jobs@hostile.example>\r\nSubject: Hi\r\n"
				+ "Date: Wed, 02 Dec 2026 10:00:00 +0000\r\nMessage-ID: <long-name@hostile.example>\r\n"
				+ "Content-Type: text/plain\r\n\r\nHello.\r\n");
		EmailMessage parsed = MimeMessages.parse(
				new java.io.ByteArrayInputStream(eml.getBytes(java.nio.charset.StandardCharsets.UTF_8)), clock.instant());
		long email = pending(u, parsed.fromAddress(), parsed.fromName());

		inbox.dismiss(u, email, true);

		assertThat(inbox.senderRules(u)).singleElement().satisfies(r -> {
			assertThat(r.fromName()).hasSize(300);
			assertThat(r.action()).isEqualTo(SenderRuleAction.IGNORE);
		});
	}

	private long pending(long userId, String fromAddress, String fromName) {
		EmailMessage m = new EmailMessage("<" + UUID.randomUUID() + "@test.local>", fromAddress, fromName,
				"Your application", SENT_AT, "Thanks for your interest.", false);
		InboundEmail e = new InboundEmail(userId, m, clock.instant());
		e.recordOutcome(InboundEmailState.PENDING_REVIEW, DetectedStatus.UNKNOWN, new BigDecimal("0.40"), "test-rule",
				null, null, null, null, EmailProcessor.NOTE_UNSURE, clock.instant());
		return emails.saveAndFlush(e).getId();
	}

	/** A {@code RECEIVED} email the classifier can't read (UNKNOWN). */
	private long received(long userId, String fromAddress, String fromName) {
		EmailMessage m = new EmailMessage("<" + UUID.randomUUID() + "@test.local>", fromAddress, fromName,
				"Weekend plans", SENT_AT, "Hi Parker, are you free on Saturday?", false);
		assertThat(emails.insertIfAbsent(userId, m, clock.instant())).isTrue();
		return jdbc.sql("SELECT id FROM inbound_emails WHERE user_id = ? AND message_id = ?")
			.params(userId, m.messageId())
			.query(Long.class)
			.single();
	}

}
