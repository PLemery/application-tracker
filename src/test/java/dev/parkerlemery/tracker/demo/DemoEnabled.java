package dev.parkerlemery.tracker.demo;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.test.context.TestPropertySource;

/**
 * Turns the demo account on. Every demo-enabled test uses exactly these properties so they share
 * one extra Spring context (and container); all other tests keep the demo off.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@TestPropertySource(properties = { "app.demo.enabled=true", "app.demo.password=" + DemoEnabled.PASSWORD })
@interface DemoEnabled {

	String EMAIL = "demo@example.com";

	String PASSWORD = "demo-pass-2026";

}
