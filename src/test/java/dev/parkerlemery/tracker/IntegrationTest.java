package dev.parkerlemery.tracker;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;

/**
 * Full-context integration test against a real PostgreSQL (Testcontainers) with MockMvc.
 * All DB/web tests share this exact configuration so Spring reuses one context and one
 * container per test run.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest
@Import({ TestcontainersConfiguration.class, TestUsers.class, ApiAuth.class })
@AutoConfigureMockMvc
@ActiveProfiles("test")
public @interface IntegrationTest {
}
