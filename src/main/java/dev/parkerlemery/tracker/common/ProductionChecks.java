package dev.parkerlemery.tracker.common;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Production-only startup checks on the secrets that {@code application-prod.yml} gives no default.
 * Needed because {@code @ConfigurationProperties} binding leaves an unresolvable placeholder as its
 * literal text: without this, a missing APP_JOBS_TOKEN would start the app with the guessable token
 * {@code "${APP_JOBS_TOKEN}"}, and a blank one would silently reject every scheduled job call. A
 * {@link BeanFactoryPostProcessor} so it runs before any ordinary bean, and its message is the
 * first error rather than a later, confusing one (e.g. "app.jwt.secret must be Base64 encoded").
 */
@Component
@Profile("prod")
class ProductionChecks implements BeanFactoryPostProcessor, EnvironmentAware {

	private Environment environment;

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
		requireSecret("app.jwt.secret", "APP_JWT_SECRET");
		requireSecret("app.jobs.token", "APP_JOBS_TOKEN");
		if (Boolean.parseBoolean(environment.getProperty("app.mail.enabled", "false").strip())) {
			requireSecret("app.mail.username", "APP_MAIL_USERNAME");
			requireSecret("app.mail.password", "APP_MAIL_PASSWORD");
			requireSecret("app.owner-email", "APP_OWNER_EMAIL");
		}
	}

	private void requireSecret(String key, String variable) {
		String value;
		try {
			// Unlike binding, Environment lookups fail on an unresolvable nested placeholder.
			value = environment.getProperty(key);
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException(key + " must be set in production (set " + variable + ")", ex);
		}
		if (value == null || value.isBlank()) {
			throw new IllegalStateException(key + " must be set in production (set " + variable + ")");
		}
	}

}
