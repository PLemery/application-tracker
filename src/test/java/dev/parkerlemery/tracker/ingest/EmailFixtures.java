package dev.parkerlemery.tracker.ingest;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;

/** Loads the {@code .eml} corpus in {@code src/test/resources/emails}. */
final class EmailFixtures {

	static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");

	private EmailFixtures() {
	}

	static EmailMessage load(String file) {
		try (InputStream in = EmailFixtures.class.getResourceAsStream("/emails/" + file)) {
			if (in == null) {
				throw new IllegalArgumentException("No fixture " + file);
			}
			return MimeMessages.parse(in, NOW);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
