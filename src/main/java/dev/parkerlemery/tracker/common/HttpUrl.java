package dev.parkerlemery.tracker.common;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/**
 * The value is an absolute {@code http://} or {@code https://} URL with a host. {@code null} and
 * blank values are valid (combine with {@code @NotBlank} to require one). Rejects
 * {@code javascript:}, {@code data:}, relative and other-scheme URLs, so the value is safe to
 * render as a link.
 */
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Constraint(validatedBy = HttpUrlValidator.class)
public @interface HttpUrl {

	String message() default "must be an http:// or https:// URL";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

}
