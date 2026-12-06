package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SalaryFormatsTest {

	final SalaryFormats formats = new SalaryFormats();

	@Test
	void usdRangePerYear() {
		assertThat(formats.format(150_000, 180_000, "USD", SalaryPeriod.YEAR)).isEqualTo("$150,000–$180,000 / year");
	}

	@Test
	void minOnlyAndMaxOnly() {
		assertThat(formats.format(150_000, null, "USD", SalaryPeriod.YEAR)).isEqualTo("From $150,000 / year");
		assertThat(formats.format(null, 75, "USD", SalaryPeriod.HOUR)).isEqualTo("Up to $75 / hour");
	}

	@Test
	void equalMinAndMaxIsOneAmount() {
		assertThat(formats.format(100_000, 100_000, "USD", null)).isEqualTo("$100,000");
	}

	@Test
	void otherCurrencyShowsItsCode() {
		assertThat(formats.format(50_000, null, "EUR", SalaryPeriod.YEAR)).isEqualTo("From EUR 50,000 / year");
		assertThat(formats.format(50_000, 60_000, "EUR", null)).isEqualTo("EUR 50,000–60,000");
	}

	@Test
	void missingCurrencyIsUsd() {
		assertThat(formats.format(150_000, 180_000, null, SalaryPeriod.YEAR)).isEqualTo("$150,000–$180,000 / year");
	}

	@Test
	void noAmountsIsNull() {
		assertThat(formats.format(null, null, "USD", SalaryPeriod.YEAR)).isNull();
	}

}
