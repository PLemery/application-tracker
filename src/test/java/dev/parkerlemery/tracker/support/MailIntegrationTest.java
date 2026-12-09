package dev.parkerlemery.tracker.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.test.context.TestPropertySource;

import dev.parkerlemery.tracker.IntegrationTest;

/**
 * {@link IntegrationTest} with mail reading turned on against a GreenMail IMAP server on
 * {@code localhost:3143} ({@code ServerSetupTest.IMAP}). Every mail integration test uses exactly this,
 * so they share one extra Spring context. Each test class registers
 * {@code GreenMailExtension(ServerSetupTest.IMAP)} with per-method lifecycle and resets the sync cursor
 * in {@code @BeforeEach}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@IntegrationTest
@TestPropertySource(properties = { "app.mail.enabled=true", "app.mail.host=localhost", "app.mail.port=3143",
		"app.mail.ssl=false", "app.mail.username=owner@test.local", "app.mail.password=test-pass",
		"app.owner-email=owner@test.local", "app.mail.since=2020-01-01" })
public @interface MailIntegrationTest {

	String OWNER_EMAIL = "owner@test.local";

	String PASSWORD = "test-pass";

}
