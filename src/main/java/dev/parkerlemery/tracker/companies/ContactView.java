package dev.parkerlemery.tracker.companies;

public record ContactView(long id, long companyId, String name, String email, String role, String linkedinUrl) {

	static ContactView of(Contact contact) {
		return new ContactView(contact.getId(), contact.getCompanyId(), contact.getName(), contact.getEmail(),
				contact.getRole(), contact.getLinkedinUrl());
	}

}
