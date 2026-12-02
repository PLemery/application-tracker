package dev.parkerlemery.tracker.companies;

import static dev.parkerlemery.tracker.companies.CompanyService.blankToNull;

import java.time.Clock;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.common.DemoLimits;
import dev.parkerlemery.tracker.common.NotFoundException;

@Service
public class ContactService {

	private final ContactRepository contacts;

	private final CompanyService companies;

	private final DemoLimits demoLimits;

	private final Clock clock;

	ContactService(ContactRepository contacts, CompanyService companies, DemoLimits demoLimits, Clock clock) {
		this.contacts = contacts;
		this.companies = companies;
		this.demoLimits = demoLimits;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<ContactView> list(long userId, long companyId) {
		companies.requireOwned(userId, companyId);
		return contacts.findByCompanyIdOrderByNameAscIdAsc(companyId).stream().map(ContactView::of).toList();
	}

	@Transactional
	public ContactView create(long userId, long companyId, ContactRequest req) {
		Company company = companies.requireOwned(userId, companyId);
		demoLimits.requireRoomFor(userId, DemoLimits.Kind.CONTACTS);
		Contact contact = new Contact(company.getId(), clock.instant());
		apply(contact, req);
		return ContactView.of(contacts.saveAndFlush(contact));
	}

	@Transactional
	public ContactView update(long userId, long contactId, ContactRequest req) {
		Contact contact = requireOwned(userId, contactId);
		apply(contact, req);
		contacts.flush();
		return ContactView.of(contact);
	}

	@Transactional
	public void delete(long userId, long contactId) {
		contacts.delete(requireOwned(userId, contactId));
	}

	private Contact requireOwned(long userId, long contactId) {
		return contacts.findOwned(userId, contactId).orElseThrow(() -> new NotFoundException("Contact"));
	}

	private static void apply(Contact contact, ContactRequest req) {
		contact.update(req.name().strip(), blankToNull(req.email()), blankToNull(req.role()),
				blankToNull(req.linkedinUrl()));
	}

}
