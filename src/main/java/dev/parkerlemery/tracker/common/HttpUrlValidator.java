package dev.parkerlemery.tracker.common;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class HttpUrlValidator implements ConstraintValidator<HttpUrl, String> {

	@Override
	public boolean isValid(String value, ConstraintValidatorContext context) {
		if (value == null || value.isBlank()) {
			return true;
		}
		try {
			URI uri = new URI(value.strip());
			String scheme = uri.getScheme();
			if (scheme == null) {
				return false;
			}
			String lower = scheme.toLowerCase(Locale.ROOT);
			return (lower.equals("http") || lower.equals("https")) && uri.getHost() != null
					&& !uri.getHost().isEmpty();
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

}
