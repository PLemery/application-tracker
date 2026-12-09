package dev.parkerlemery.tracker.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.function.BiFunction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.parkerlemery.tracker.common.AppProperties;
import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;

/**
 * Reads the configured folder (a Gmail label) over IMAP. Each {@link #fetch} is one session, opened
 * read-only and closed before it returns, so mail is never flagged, moved or deleted. Nothing is
 * checked or connected at startup, so this bean exists even when mail is disabled. The password is
 * never logged and never put in an exception message.
 */
@Component
public class ImapEmailSource implements EmailSource {

	private static final Logger log = LoggerFactory.getLogger(ImapEmailSource.class);

	private static final String TIMEOUT_MS = "20000";

	private final AppProperties.Mail mail;

	private final Clock clock;

	private final BiFunction<MimeMessage, Instant, EmailMessage> parser;

	@Autowired
	public ImapEmailSource(AppProperties properties, Clock clock) {
		this(properties.mail(), clock);
	}

	ImapEmailSource(AppProperties.Mail mail, Clock clock) {
		this(mail, clock, MimeMessages::parse);
	}

	/** {@code parser} is a seam for tests; production uses {@link MimeMessages#parse(MimeMessage, Instant)}. */
	ImapEmailSource(AppProperties.Mail mail, Clock clock, BiFunction<MimeMessage, Instant, EmailMessage> parser) {
		this.mail = mail;
		this.clock = clock;
		this.parser = parser;
	}

	@Override
	public String sourceKey() {
		return mail.username() + ":" + mail.folder();
	}

	@Override
	public FetchResult fetch(SyncCursor cursor, LocalDate since, int limit) {
		Objects.requireNonNull(cursor, "cursor");
		if (limit <= 0) {
			throw new IllegalArgumentException("limit must be positive");
		}
		requireSet(mail.host(), "app.mail.host");
		requireSet(mail.username(), "app.mail.username");
		String protocol = mail.ssl() ? "imaps" : "imap";
		Session session = Session.getInstance(sessionProperties(protocol));
		Store store = null;
		try {
			store = session.getStore(protocol);
			store.connect(mail.host(), mail.port(), mail.username(), mail.password());
			Folder folder = store.getFolder(mail.folder());
			if (!folder.exists()) {
				throw new IllegalStateException("IMAP folder '" + mail.folder() + "' does not exist for "
						+ mail.username() + " (create the Gmail label or set app.mail.folder)");
			}
			folder.open(Folder.READ_ONLY);
			try {
				return read(folder, cursor, since, limit);
			}
			finally {
				closeQuietly(folder);
			}
		}
		catch (MessagingException ex) {
			throw new IllegalStateException(
					"Could not read IMAP folder '" + mail.folder() + "' on " + mail.host() + ":" + mail.port(), ex);
		}
		finally {
			closeQuietly(store);
		}
	}

	private static void requireSet(String value, String key) {
		if (value == null || value.isBlank()) {
			throw new IllegalStateException(key + " is not set, so the mailbox cannot be read");
		}
	}

	/** Package-private for tests. */
	Properties sessionProperties(String protocol) {
		Properties props = new Properties();
		props.put("mail.store.protocol", protocol);
		props.put("mail." + protocol + ".connectiontimeout", TIMEOUT_MS);
		props.put("mail." + protocol + ".timeout", TIMEOUT_MS);
		// BODY.PEEK, so reading a body never sets \Seen (the folder is also opened read-only)
		props.put("mail." + protocol + ".peek", "true");
		// Verify that the TLS certificate names the host we connected to (only used by imaps).
		props.put("mail.imaps.ssl.checkserveridentity", "true");
		return props;
	}

	/**
	 * Messages with UID above the cursor (or all, if the folder's UIDVALIDITY changed) whose internal
	 * date is on or after {@code since}, in UID order, at most {@code limit}.
	 */
	private FetchResult read(Folder folder, SyncCursor cursor, LocalDate since, int limit) throws MessagingException {
		UIDFolder uids = (UIDFolder) folder;
		long uidValidity = uids.getUIDValidity();
		long after = uidValidity == cursor.uidValidity() ? cursor.lastUid() : 0;

		// "n:*" always includes the highest UID even when it is below n, so filter again by UID.
		Message[] candidates = Arrays.stream(uids.getMessagesByUID(after + 1, UIDFolder.LASTUID))
			.filter(Objects::nonNull)
			.toArray(Message[]::new);
		FetchProfile uidProfile = new FetchProfile();
		uidProfile.add(UIDFolder.FetchProfileItem.UID);
		folder.fetch(candidates, uidProfile);
		candidates = Arrays.stream(candidates).filter(m -> uid(uids, m) > after).toArray(Message[]::new);

		Message[] matching = candidates.length == 0 || since == null ? candidates
				: folder.search(new ReceivedDateTerm(ComparisonTerm.GE, startOf(since)), candidates);
		List<Message> batch = Arrays.stream(matching)
			.sorted(Comparator.comparingLong(m -> uid(uids, m)))
			.limit(limit)
			.toList();

		FetchProfile contentProfile = new FetchProfile();
		contentProfile.add(FetchProfile.Item.ENVELOPE);
		contentProfile.add(FetchProfile.Item.CONTENT_INFO);
		folder.fetch(batch.toArray(Message[]::new), contentProfile);

		Instant now = clock.instant();
		List<EmailMessage> messages = new ArrayList<>(batch.size());
		List<EmailMessage> unreadable = new ArrayList<>();
		long lastUid = after;
		int skipped = 0;
		for (Message m : batch) {
			long uid = uid(uids, m);
			try {
				messages.add(parser.apply((MimeMessage) m, now));
			}
			catch (RuntimeException ex) {
				if (!folder.isOpen()) {
					// a lost connection, not a bad email: fail the whole batch so the cursor does not move
					throw new IllegalStateException("IMAP connection lost while reading '" + mail.folder() + "'", ex);
				}
				log.warn("Unreadable email uid={} in folder {} ({}); stored for review", uid, mail.folder(),
						ex.getClass().getSimpleName());
				unreadable.add(MimeMessages.placeholder((MimeMessage) m, uidValidity, uid, now));
				skipped++;
			}
			lastUid = uid;
		}
		if (!folder.isOpen()) {
			// MimeMessages tolerates unreadable body parts, which a dropped connection also looks like
			throw new IllegalStateException("IMAP connection lost while reading '" + mail.folder() + "'");
		}
		return new FetchResult(messages, new SyncCursor(uidValidity, lastUid), matching.length <= limit,
				skipped, unreadable);
	}

	/**
	 * Midnight at the start of {@code since} in the JVM's default zone: Jakarta Mail turns the date
	 * into the IMAP {@code SINCE} day using that zone, so this sends exactly {@code since}.
	 */
	private static Date startOf(LocalDate since) {
		return Date.from(since.atStartOfDay(ZoneId.systemDefault()).toInstant());
	}

	private static long uid(UIDFolder folder, Message m) {
		try {
			return folder.getUID(m);
		}
		catch (MessagingException ex) {
			throw new IllegalStateException("Could not read an IMAP message UID", ex);
		}
	}

	private static void closeQuietly(Folder folder) {
		try {
			if (folder.isOpen()) {
				folder.close(false);
			}
		}
		catch (MessagingException ex) {
			log.debug("Could not close IMAP folder", ex);
		}
	}

	private static void closeQuietly(Store store) {
		if (store == null) {
			return;
		}
		try {
			store.close();
		}
		catch (MessagingException ex) {
			log.debug("Could not close IMAP store", ex);
		}
	}

}
