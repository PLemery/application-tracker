package dev.parkerlemery.tracker.common;

import java.util.Set;

import jakarta.validation.ConstraintViolation;

import org.springframework.validation.BindingResult;

/** Helpers for page forms that validate a service request built from the form. */
public final class FormErrors {

	private FormErrors() {
	}

	/** Bean Validation violations of the service request, as field errors not already on the form. */
	public static void reject(Set<? extends ConstraintViolation<?>> violations, BindingResult binding) {
		for (ConstraintViolation<?> v : violations) {
			String field = v.getPropertyPath().toString();
			if (!binding.hasFieldErrors(field)) {
				binding.rejectValue(field, field + ".invalid", v.getMessage());
			}
		}
	}

}
