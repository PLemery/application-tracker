package dev.parkerlemery.tracker.ingest;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;

import jakarta.mail.Address;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

/**
 * Reduces a MIME message to the {@link EmailMessage} that is stored: message id, sender, subject,
 * {@code Date} and a text body. Attachments, raw HTML and other headers are dropped. The content is
 * untrusted, so nothing it references is fetched and HTML is only ever turned into plain text.
 */
final class MimeMessages {

	static final int MAX_BODY_CHARS = 20_000;

	/**
	 * Longest Message-ID stored as is; a longer one is replaced by its hash. It sits in a btree unique index, and
	 * Postgres refuses an index row over about 2704 bytes, so one hostile email would otherwise wedge every fetch.
	 */
	static final int MAX_MESSAGE_ID_CHARS = 250;

	static final int MAX_SUBJECT_CHARS = 1000;

	/** {@code sender_rules (from_address, from_name)} is a btree unique index too. */
	static final int MAX_FROM_NAME_CHARS = 300;

	static final int MAX_FROM_ADDRESS_CHARS = 320;

	/** Guards against maliciously deep multipart nesting. */
	private static final int MAX_DEPTH = 20;

	private static final Pattern BLANK_RUNS = Pattern.compile("\n{3,}");

	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	/** {@code Precedence} values that mark bulk mail. */
	private static final Set<String> BULK_PRECEDENCE = Set.of("bulk", "list", "junk");

	private static final Pattern HORIZONTAL_SPACE = Pattern.compile("[ \\t\\u00A0\\u2007\\u202F]+");

	private MimeMessages() {
	}

	/** Parses a raw RFC 822 message (an {@code .eml}). */
	static EmailMessage parse(InputStream eml, Instant now) {
		try {
			return parse(new MimeMessage(Session.getInstance(new Properties()), eml), now);
		}
		catch (MessagingException ex) {
			throw new IllegalArgumentException("Unreadable email", ex);
		}
	}

	/**
	 * Parses a message. {@code fromAddress} is lowercased ({@code "unknown"} if there is no usable
	 * {@code From}), {@code subject} and {@code bodyText} are never null, and {@code sentAt} is the
	 * {@code Date} header, or {@code now} if it is missing or in the future. {@code bulk} is set by
	 * {@link #isBulk}.
	 */
	static EmailMessage parse(MimeMessage message, Instant now) {
		try {
			InternetAddress from = firstFrom(message);
			String fromAddress = from == null || isBlank(from.getAddress()) ? "unknown"
					: truncate(clean(from.getAddress()).strip().toLowerCase(Locale.ROOT), MAX_FROM_ADDRESS_CHARS);
			String fromName = from == null || isBlank(from.getPersonal()) ? null
					: truncate(clean(from.getPersonal()).strip(), MAX_FROM_NAME_CHARS);
			String subject = message.getSubject() == null ? ""
					: truncate(clean(message.getSubject()).strip(), MAX_SUBJECT_CHARS);
			return new EmailMessage(messageId(message), fromAddress, fromName, subject, sentAt(message, now),
					body(message), isBulk(message));
		}
		catch (MessagingException ex) {
			throw new IllegalArgumentException("Unreadable email", ex);
		}
	}

	/**
	 * A stand-in for a message {@link #parse} could not read: whatever of its sender, subject, {@code Date} and
	 * Message-ID can still be read (each on its own, capped as in {@link #parse}), and no body. Without a usable
	 * Message-ID it gets {@code <unreadable-{uidValidity}-{uid}@imap>}, so later fetches deduplicate it (a UID is
	 * only unique within one UIDVALIDITY). Never throws.
	 */
	static EmailMessage placeholder(MimeMessage message, long uidValidity, long uid, Instant now) {
		InternetAddress from = firstFrom(message);
		String fromAddress = "unknown";
		String fromName = null;
		try {
			if (from != null && !isBlank(from.getAddress())) {
				fromAddress = truncate(clean(from.getAddress()).strip().toLowerCase(Locale.ROOT),
						MAX_FROM_ADDRESS_CHARS);
			}
			if (from != null && !isBlank(from.getPersonal())) {
				fromName = truncate(clean(from.getPersonal()).strip(), MAX_FROM_NAME_CHARS);
			}
		}
		catch (RuntimeException ex) {
			// keep the defaults
		}
		String subject = "";
		try {
			String raw = message.getSubject();
			subject = raw == null ? "" : truncate(clean(raw).strip(), MAX_SUBJECT_CHARS);
		}
		catch (MessagingException | RuntimeException ex) {
			// keep the default
		}
		Instant sentAt = now;
		try {
			sentAt = sentAt(message, now);
		}
		catch (MessagingException | RuntimeException ex) {
			// keep the default
		}
		String messageId = "<unreadable-" + uidValidity + "-" + uid + "@imap>";
		try {
			String id = message.getMessageID();
			if (!isBlank(id)) {
				messageId = messageId(message);
			}
		}
		catch (MessagingException | RuntimeException ex) {
			// keep the synthetic id
		}
		return new EmailMessage(messageId, fromAddress, fromName, subject, sentAt, "", false);
	}

	private static InternetAddress firstFrom(MimeMessage message) {
		try {
			Address[] from = message.getFrom();
			if (from != null) {
				for (Address a : from) {
					if (a instanceof InternetAddress ia) {
						return ia;
					}
				}
			}
		}
		catch (MessagingException | RuntimeException ex) {
			// a malformed From header is treated as missing
		}
		return null;
	}

	/**
	 * Whether the message was sent as bulk mail: it has a {@code List-Unsubscribe} or {@code List-Id}
	 * header, or {@code Precedence} is {@code bulk}, {@code list} or {@code junk} (any case). A header
	 * that cannot be read counts as absent, so this never makes an email unreadable.
	 */
	private static boolean isBulk(MimeMessage message) {
		try {
			if (message.getHeader("List-Unsubscribe") != null || message.getHeader("List-Id") != null) {
				return true;
			}
			String[] precedence = message.getHeader("Precedence");
			if (precedence != null) {
				for (String value : precedence) {
					if (value != null && BULK_PRECEDENCE.contains(value.strip().toLowerCase(Locale.ROOT))) {
						return true;
					}
				}
			}
		}
		catch (MessagingException | RuntimeException ex) {
			// an unreadable header is treated as missing
		}
		return false;
	}

	private static String messageId(MimeMessage message) throws MessagingException {
		String id = message.getMessageID();
		if (!isBlank(id)) {
			String cleaned = clean(id).strip();
			return cleaned.length() > MAX_MESSAGE_ID_CHARS ? "<sha256-" + sha256(cleaned) + ">" : cleaned;
		}
		String key = String.join("\n", raw(message, "From"), raw(message, "Date"), raw(message, "Subject"));
		return "<synthetic-" + sha256(key) + ">";
	}

	/** At most {@code max} chars, never splitting a surrogate pair. */
	static String truncate(String s, int max) {
		if (s.length() <= max) {
			return s;
		}
		int end = Character.isHighSurrogate(s.charAt(max - 1)) ? max - 1 : max;
		return s.substring(0, end);
	}

	private static String raw(MimeMessage message, String header) throws MessagingException {
		String value = message.getHeader(header, ",");
		return value == null ? "" : value;
	}

	private static Instant sentAt(MimeMessage message, Instant now) throws MessagingException {
		Date date = message.getSentDate();
		if (date == null) {
			return now;
		}
		Instant sent = date.toInstant();
		return sent.isAfter(now) ? now : sent;
	}

	/**
	 * The text body, or {@code ""} if none can be read. A broken part never makes the whole email
	 * unreadable: the headers alone are enough to classify it.
	 */
	private static String body(MimeMessage message) {
		Bodies found = new Bodies();
		walk(message, 0, found);
		String text = found.plain != null ? normalizePlain(found.plain)
				: found.html != null ? htmlToText(found.html) : "";
		return cap(text);
	}

	/**
	 * Records the first non-blank text/plain and text/html part, depth first, skipping attachments.
	 * A part that cannot be parsed or decoded (malformed headers, bad base64, ...) is skipped along
	 * with its children; its siblings are still visited.
	 */
	private static void walk(Part part, int depth, Bodies found) {
		if (depth > MAX_DEPTH || found.plain != null) {
			return;
		}
		try {
			if (depth > 0 && isAttachment(part)) {
				return;
			}
			if (part.isMimeType("multipart/*")) {
				if (part.getContent() instanceof Multipart mp) {
					int count = mp.getCount();
					for (int i = 0; i < count; i++) {
						walk(mp.getBodyPart(i), depth + 1, found);
					}
				}
			}
			else if (part.isMimeType("message/rfc822")) {
				if (part.getContent() instanceof Part nested) {
					walk(nested, depth + 1, found);
				}
			}
			else if (part.isMimeType("text/plain")) {
				String text = text(part);
				if (!text.isBlank()) {
					found.plain = text;
				}
			}
			else if (part.isMimeType("text/html") && found.html == null) {
				String html = text(part);
				if (!html.isBlank()) {
					found.html = html;
				}
			}
		}
		catch (MessagingException | IOException | RuntimeException ex) {
			// untrusted, possibly malformed input: skip this part
		}
	}

	private static boolean isAttachment(Part part) throws MessagingException {
		return Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition()) || part.getFileName() != null;
	}

	/** A text part's decoded content; an unknown charset falls back to UTF-8. */
	private static String text(Part part) throws MessagingException, IOException {
		try {
			Object content = part.getContent();
			if (content instanceof String s) {
				return s;
			}
		}
		catch (UnsupportedEncodingException ex) {
			// fall through to the raw bytes
		}
		try (InputStream in = part.getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static String normalizePlain(String text) {
		return BLANK_RUNS.matcher(clean(text).replace("\r\n", "\n").replace('\r', '\n')).replaceAll("\n\n").strip();
	}

	/**
	 * HTML to text: script, style and similar content is dropped, block elements start and end a
	 * line, {@code <br>} is a line break, and runs of three or more newlines collapse to two.
	 */
	private static String htmlToText(String html) {
		Document doc = Jsoup.parse(html);
		doc.select("script, style, noscript, template, head, title").remove();
		StringBuilder out = new StringBuilder();
		doc.body().traverse(new NodeVisitor() {
			@Override
			public void head(Node node, int depth) {
				if (node instanceof TextNode t) {
					String s = WHITESPACE.matcher(t.getWholeText()).replaceAll(" ");
					if (!s.isBlank() || !endsLine(out)) {
						out.append(s);
					}
				}
				else if (node instanceof Element e) {
					if (e.normalName().equals("br")) {
						out.append('\n');
					}
					else if (e.isBlock()) {
						newline(out);
					}
				}
			}

			@Override
			public void tail(Node node, int depth) {
				if (node instanceof Element e && e.isBlock()) {
					newline(out);
				}
			}
		});
		StringBuilder lines = new StringBuilder(out.length());
		for (String line : clean(out.toString()).split("\n", -1)) {
			lines.append(HORIZONTAL_SPACE.matcher(line).replaceAll(" ").strip()).append('\n');
		}
		return BLANK_RUNS.matcher(lines).replaceAll("\n\n").strip();
	}

	private static boolean endsLine(StringBuilder out) {
		return out.isEmpty() || out.charAt(out.length() - 1) == '\n';
	}

	private static void newline(StringBuilder out) {
		if (!endsLine(out)) {
			out.append('\n');
		}
	}

	/** Truncates to {@link #MAX_BODY_CHARS} without splitting a surrogate pair. */
	private static String cap(String text) {
		if (text.length() <= MAX_BODY_CHARS) {
			return text;
		}
		int end = Character.isHighSurrogate(text.charAt(MAX_BODY_CHARS - 1)) ? MAX_BODY_CHARS - 1 : MAX_BODY_CHARS;
		return text.substring(0, end);
	}

	/** Postgres {@code text} cannot hold NUL. */
	private static String clean(String s) {
		return s.indexOf('\0') < 0 ? s : s.replace("\0", "");
	}

	private static boolean isBlank(String s) {
		return s == null || s.isBlank();
	}

	private static String sha256(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static final class Bodies {

		String plain;

		String html;

	}

}
