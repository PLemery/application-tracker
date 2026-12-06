package dev.parkerlemery.tracker.common;

import org.springframework.core.MethodParameter;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import dev.parkerlemery.tracker.auth.AppUserPrincipal;

/** Resolves {@link CurrentUserId} parameters from the current {@link Authentication}. */
class CurrentUserIdArgumentResolver implements HandlerMethodArgumentResolver {

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		Class<?> type = parameter.getParameterType();
		return parameter.hasParameterAnnotation(CurrentUserId.class) && (type == long.class || type == Long.class);
	}

	@Override
	public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
			NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		Object principal = auth == null ? null : auth.getPrincipal();
		if (principal instanceof AppUserPrincipal user) {
			return user.id();
		}
		if (principal instanceof Jwt jwt) {
			return Long.parseLong(jwt.getSubject());
		}
		throw new AuthenticationCredentialsNotFoundException("Not signed in");
	}

}
