package dev.parkerlemery.tracker.auth;

import java.util.Collection;
import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** The authenticated user. {@code getUsername()} is the (lowercased) email. */
public record AppUserPrincipal(long id, String email, String passwordHash, boolean demo, boolean locked)
		implements UserDetails {

	private static final List<GrantedAuthority> AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_USER"));

	static AppUserPrincipal of(User user, boolean locked) {
		return new AppUserPrincipal(user.getId(), user.getEmail(), user.getPasswordHash(), user.isDemo(), locked);
	}

	@Override
	public String getUsername() {
		return email;
	}

	@Override
	public String getPassword() {
		return passwordHash;
	}

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return AUTHORITIES;
	}

	@Override
	public boolean isAccountNonLocked() {
		return !locked;
	}

	@Override
	public String toString() {
		return "AppUserPrincipal[id=" + id + ", email=" + email + ", demo=" + demo + ", locked=" + locked + "]";
	}

}
