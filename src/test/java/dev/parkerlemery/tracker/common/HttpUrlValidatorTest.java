package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class HttpUrlValidatorTest {

	private final HttpUrlValidator validator = new HttpUrlValidator();

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "   ", "http://example.com", "https://example.com/jobs/123?ref=x#top",
			"HTTPS://Example.com", "https://localhost:8080/path" })
	void accepts(String value) {
		assertThat(validator.isValid(value, null)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "example.com", "/relative/path", "javascript:alert(1)", "ftp://example.com",
			"mailto:a@b.com", "https://", "https:///path", "http://exa mple.com", "data:text/html,hi" })
	void rejects(String value) {
		assertThat(validator.isValid(value, null)).isFalse();
	}

}
