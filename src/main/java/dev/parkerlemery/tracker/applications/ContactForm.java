package dev.parkerlemery.tracker.applications;

import dev.parkerlemery.tracker.companies.ContactRequest;

/** The detail page's add-contact form; the rules are {@link ContactRequest}'s. */
public class ContactForm {

	private String name;

	private String email;

	private String role;

	private String linkedinUrl;

	ContactRequest toRequest() {
		return new ContactRequest(name, email, role, linkedinUrl);
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}

	public String getEmail() {
		return email;
	}

	public void setEmail(String email) {
		this.email = email;
	}

	public String getRole() {
		return role;
	}

	public void setRole(String role) {
		this.role = role;
	}

	public String getLinkedinUrl() {
		return linkedinUrl;
	}

	public void setLinkedinUrl(String linkedinUrl) {
		this.linkedinUrl = linkedinUrl;
	}

}
