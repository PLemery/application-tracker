package dev.parkerlemery.tracker.common;

import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Locale;

import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import org.springframework.core.ResolvableType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

/**
 * Trims bound request strings and binds blank ones as {@code null}, so an empty form field means
 * "no value". Forms with a password field are left alone: form login (Spring Security's filter)
 * never trims, so a password trimmed at registration could never sign in.
 */
@ControllerAdvice(annotations = Controller.class)
class PageFormAdvice {

	@InitBinder
	void trimStrings(WebDataBinder binder) {
		if (!hasPasswordField(targetClass(binder))) {
			binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
		}
	}

	/** The bound type: a JavaBean target, or the type a record is about to be constructed as. */
	private static Class<?> targetClass(WebDataBinder binder) {
		if (binder.getTarget() != null) {
			return binder.getTarget().getClass();
		}
		ResolvableType type = binder.getTargetType();
		return type == null ? null : type.resolve();
	}

	static boolean hasPasswordField(Class<?> type) {
		if (type == null) {
			return false;
		}
		if (type.isRecord()) {
			return Arrays.stream(type.getRecordComponents())
				.map(RecordComponent::getName)
				.anyMatch(PageFormAdvice::isPasswordName);
		}
		for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
			if (Arrays.stream(c.getDeclaredFields()).map(Field::getName).anyMatch(PageFormAdvice::isPasswordName)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isPasswordName(String name) {
		return name.toLowerCase(Locale.ROOT).contains("password");
	}

}
