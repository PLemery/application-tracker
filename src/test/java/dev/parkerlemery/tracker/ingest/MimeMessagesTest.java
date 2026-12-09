package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Properties;

import org.junit.jupiter.api.Test;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/** {@link MimeMessages}: turning a raw email into the stored {@link EmailMessage}. */
class MimeMessagesTest {

	private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");

	@Test
	void prefersPlainTextPart() {
		EmailMessage m = parse("""
				From: Acme Recruiting <Jobs@Acme.example>
				Subject: Thanks for applying
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <alt-1@acme.example>
				MIME-Version: 1.0
				Content-Type: multipart/alternative; boundary="b1"

				--b1
				Content-Type: text/plain; charset=UTF-8

				Plain version.
				--b1
				Content-Type: text/html; charset=UTF-8

				<p>HTML version.</p>
				--b1--
				""");

		assertThat(m.bodyText()).isEqualTo("Plain version.");
		assertThat(m.messageId()).isEqualTo("<alt-1@acme.example>");
		assertThat(m.fromAddress()).isEqualTo("jobs@acme.example");
		assertThat(m.fromName()).isEqualTo("Acme Recruiting");
		assertThat(m.subject()).isEqualTo("Thanks for applying");
		assertThat(m.sentAt()).isEqualTo(Instant.parse("2026-12-05T09:30:00Z"));
	}

	@Test
	void convertsHtmlOnlyBodyToTextKeepingLineBreaks() {
		EmailMessage m = parse("""
				From: jobs@acme.example
				Subject: Update
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <html-1@acme.example>
				MIME-Version: 1.0
				Content-Type: text/html; charset=UTF-8

				<html><head><style>p { color: red; }</style><script>track()</script></head>
				<body><p>Hi</p><p>Thanks for applying</p>
				<div>Line   one<br>Line two<br><br><br><br>After gap</div><table><tr><td>Cell</td></tr></table></body></html>
				""");

		assertThat(m.bodyText()).isEqualTo("Hi\nThanks for applying\nLine one\nLine two\n\nAfter gap\nCell");
		assertThat(m.bodyText()).doesNotContain("track", "color", "<");
		assertThat(m.fromName()).isNull();
	}

	@Test
	void missingMessageIdGetsStableSyntheticId() {
		String eml = """
				From: Acme <jobs@acme.example>
				Subject: No id here
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Content-Type: text/plain

				Body.
				""";

		EmailMessage first = parse(eml);
		EmailMessage second = parse(eml);
		EmailMessage otherSubject = parse(eml.replace("No id here", "Different"));

		assertThat(first.messageId()).startsWith("<synthetic-").endsWith(">");
		assertThat(second.messageId()).isEqualTo(first.messageId());
		assertThat(otherSubject.messageId()).isNotEqualTo(first.messageId());
	}

	@Test
	void usesDateHeaderThenFallsBackToNow() {
		EmailMessage dated = parse("""
				From: jobs@acme.example
				Subject: Dated
				Date: Fri, 04 Dec 2026 08:00:00 -0500
				Message-ID: <dated@acme.example>
				Content-Type: text/plain

				x
				""");
		EmailMessage undated = parse("""
				From: jobs@acme.example
				Subject: Undated
				Message-ID: <undated@acme.example>
				Content-Type: text/plain

				x
				""");

		assertThat(dated.sentAt()).isEqualTo(Instant.parse("2026-12-04T13:00:00Z"));
		assertThat(undated.sentAt()).isEqualTo(NOW);
	}

	@Test
	void futureDateIsClampedToNow() {
		EmailMessage m = parse("""
				From: jobs@acme.example
				Subject: From the future
				Date: Mon, 07 Dec 2026 12:00:00 +0000
				Message-ID: <future@acme.example>
				Content-Type: text/plain

				x
				""");

		assertThat(m.sentAt()).isEqualTo(NOW);
	}

	@Test
	void capsBodyAt20000Chars() {
		String longBody = "a".repeat(MimeMessages.MAX_BODY_CHARS + 500);
		EmailMessage m = parse("""
				From: jobs@acme.example
				Subject: Long
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <long@acme.example>
				Content-Type: text/plain

				""" + longBody + "\n");

		assertThat(MimeMessages.MAX_BODY_CHARS).isEqualTo(20_000);
		assertThat(m.bodyText()).hasSize(20_000);
	}

	@Test
	void decodesEncodedWordSubjectAndLatin1Body() throws IOException {
		EmailMessage m = parseResource("parse-latin1.eml");

		assertThat(m.subject()).isEqualTo("Thanks for applying 🎉");
		assertThat(m.bodyText()).isEqualTo("Your résumé was received.");
		assertThat(m.fromName()).isEqualTo("Renée at Brightwater");
		assertThat(m.fromAddress()).isEqualTo("recruiting@brightwater.example");
	}

	@Test
	void keepsMarkupAsLiteralTextInSubject() {
		EmailMessage m = parse("""
				From: jobs@acme.example
				Subject: <script>alert(1)</script>
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <xss@acme.example>
				Content-Type: text/plain

				x
				""");

		assertThat(m.subject()).isEqualTo("<script>alert(1)</script>");
	}

	@Test
	void ignoresAttachments() throws IOException {
		EmailMessage m = parseResource("parse-attachment.eml");

		assertThat(m.bodyText()).isEqualTo("See the attached offer letter.");
		assertThat(m.bodyText()).doesNotContain("PDF");
	}

	@Test
	void malformedDispositionOnOnePartSkipsOnlyThatPart() {
		EmailMessage m = parse("""
				From: Acme Recruiting <jobs@acme.example>
				Subject: Interview invitation
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <bad-disp@acme.example>
				MIME-Version: 1.0
				Content-Type: multipart/mixed; boundary="m"

				--m
				Content-Type: application/pdf
				Content-Disposition: attachment; filename="unterminated

				%PDF-1.4
				--m
				Content-Type: text/plain; charset=UTF-8

				Please pick a time.
				--m--
				""");

		assertThat(m.subject()).isEqualTo("Interview invitation");
		assertThat(m.fromAddress()).isEqualTo("jobs@acme.example");
		assertThat(m.bodyText()).isEqualTo("Please pick a time.");
	}

	@Test
	void undecodableTextPartFallsBackWithoutLosingHeaders() {
		EmailMessage m = parse("""
				From: Acme Recruiting <jobs@acme.example>
				Subject: Offer details
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <bad-b64@acme.example>
				MIME-Version: 1.0
				Content-Type: multipart/alternative; boundary="a"

				--a
				Content-Type: text/plain; charset=UTF-8
				Content-Transfer-Encoding: base64

				QQ
				--a
				Content-Type: text/html; charset=UTF-8

				<p>Offer attached</p>
				--a--
				""");

		assertThat(m.subject()).isEqualTo("Offer details");
		assertThat(m.fromAddress()).isEqualTo("jobs@acme.example");
		assertThat(m.bodyText()).isEqualTo("Offer attached");
	}

	@Test
	void blankPlainPartFallsThroughToHtml() {
		EmailMessage m = parse("""
				From: jobs@acme.example
				Subject: Blank plain
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <blank-plain@acme.example>
				MIME-Version: 1.0
				Content-Type: multipart/alternative; boundary="a"

				--a
				Content-Type: text/plain; charset=UTF-8

				\s\s
				--a
				Content-Type: text/html; charset=UTF-8

				<p>The real message</p>
				--a--
				""");

		assertThat(m.bodyText()).isEqualTo("The real message");
	}

	@Test
	void ignoresTextAttachmentsAndUsesHtmlBody() {
		EmailMessage m = parse("""
				From: jobs@acme.example
				Subject: Notes attached
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <txt-attach@acme.example>
				MIME-Version: 1.0
				Content-Type: multipart/mixed; boundary="m"

				--m
				Content-Type: text/plain; name="notes.txt"
				Content-Disposition: attachment; filename="notes.txt"

				attached notes
				--m
				Content-Type: text/html; charset=UTF-8

				<p>Real body</p>
				--m--
				""");

		assertThat(m.bodyText()).isEqualTo("Real body");
	}

	@Test
	void missingHeadersGetSafeDefaults() {
		EmailMessage m = parse("""
				Message-ID: <bare@acme.example>
				Content-Type: text/plain

				""");

		assertThat(m.fromAddress()).isEqualTo("unknown");
		assertThat(m.fromName()).isNull();
		assertThat(m.subject()).isEmpty();
		assertThat(m.bodyText()).isEmpty();
		assertThat(m.sentAt()).isEqualTo(NOW);
	}

	@Test
	void parsesAJakartaMimeMessage() throws Exception {
		MimeMessage message = new MimeMessage(Session.getInstance(new Properties()),
				new ByteArrayInputStream(crlf("""
						From: jobs@acme.example
						Subject: Direct
						Date: Sat, 05 Dec 2026 09:30:00 +0000
						Message-ID: <direct@acme.example>
						Content-Type: text/plain

						Hello.
						""")));

		EmailMessage m = MimeMessages.parse(message, NOW);

		assertThat(m.messageId()).isEqualTo("<direct@acme.example>");
		assertThat(m.bodyText()).isEqualTo("Hello.");
	}

	@Test
	void listUnsubscribeMarksBulk() {
		EmailMessage m = parse(withHeader("List-Unsubscribe: <mailto:unsubscribe@alerts.example>"));

		assertThat(m.bulk()).isTrue();
	}

	@Test
	void listIdMarksBulk() {
		EmailMessage m = parse(withHeader("List-Id: Job Alerts <alerts.jobs.example>"));

		assertThat(m.bulk()).isTrue();
	}

	@Test
	void precedenceBulkMarksBulk() {
		assertThat(parse(withHeader("Precedence: bulk")).bulk()).isTrue();
		assertThat(parse(withHeader("Precedence: LIST")).bulk()).isTrue();
		assertThat(parse(withHeader("Precedence:  Junk ")).bulk()).isTrue();
	}

	@Test
	void precedenceFirstClassIsNotBulk() {
		EmailMessage m = parse(withHeader("Precedence: first-class"));

		assertThat(m.bulk()).isFalse();
	}

	@Test
	void noListHeadersIsNotBulk() {
		EmailMessage m = parse(withHeader("X-Mailer: Acme ATS"));

		assertThat(m.bulk()).isFalse();
	}

	/** Message-ID sits in a btree unique index (rows over ~2704 bytes are refused): a long one is hashed. */
	@Test
	void longMessageIdIsReplacedByItsHash() throws Exception {
		String longId = "<" + "a".repeat(300) + "@hostile.example>";
		EmailMessage m = parse(withMessageId(longId));

		String expected = "<sha256-" + java.util.HexFormat.of()
			.formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(longId.getBytes(StandardCharsets.UTF_8)))
				+ ">";
		assertThat(m.messageId()).isEqualTo(expected);
		assertThat(parse(withMessageId("<" + "b".repeat(230) + "@x.example>")).messageId())
			.isEqualTo("<" + "b".repeat(230) + "@x.example>");
	}

	@Test
	void capsSubjectFromNameAndFromAddress() {
		EmailMessage m = parse("""
				From: "%s" <%s@acme.example>
				Subject: %s
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <caps@acme.example>
				Content-Type: text/plain

				Hello.
				""".formatted("N".repeat(1000), "a".repeat(1000), "S".repeat(5000)));

		assertThat(m.subject()).hasSize(1000);
		assertThat(m.fromName()).hasSize(300);
		assertThat(m.fromAddress()).hasSize(320).startsWith("aaa");
	}

	private static String withMessageId(String id) {
		return """
				From: jobs@acme.example
				Subject: Hello
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: %s
				Content-Type: text/plain

				Hello.
				""".formatted(id);
	}

	private static String withHeader(String header) {
		return """
				From: Job Alerts <alerts@jobs.example>
				Subject: 25 new jobs for you
				Date: Sat, 05 Dec 2026 09:30:00 +0000
				Message-ID: <alert-1@jobs.example>
				%s
				Content-Type: text/plain

				New jobs.
				""".formatted(header);
	}

	private static EmailMessage parse(String eml) {
		return MimeMessages.parse(new ByteArrayInputStream(crlf(eml)), NOW);
	}

	private static EmailMessage parseResource(String name) throws IOException {
		try (InputStream in = MimeMessagesTest.class.getResourceAsStream("/emails/" + name)) {
			assertThat(in).as(name).isNotNull();
			return MimeMessages.parse(in, NOW);
		}
	}

	private static byte[] crlf(String eml) {
		return eml.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
	}

}
