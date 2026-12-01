package dev.parkerlemery.tracker.applications;

import java.text.NumberFormat;
import java.util.Locale;

import org.springframework.stereotype.Component;

/**
 * Salary display for pages, called as {@code ${@salaryFormats.format(job)}}: "$150,000–$180,000 /
 * year", "From $150,000", "Up to $75 / hour", or "EUR 50,000–60,000" for other currencies. No
 * currency means USD. Null when there is no amount, so the template can omit the line.
 */
@Component("salaryFormats")
public class SalaryFormats {

	private static final String USD = "USD";

	public String format(ApplicationDetails job) {
		return format(job.salaryMin(), job.salaryMax(), job.salaryCurrency(), job.salaryPeriod());
	}

	String format(Integer min, Integer max, String currency, SalaryPeriod period) {
		if (min == null && max == null) {
			return null;
		}
		boolean usd = currency == null || USD.equals(currency);
		String prefix = usd ? "$" : currency + " ";
		String amounts;
		if (min != null && max != null) {
			amounts = min.equals(max) ? prefix + number(min)
					: prefix + number(min) + "–" + (usd ? prefix : "") + number(max);
		}
		else if (min != null) {
			amounts = "From " + prefix + number(min);
		}
		else {
			amounts = "Up to " + prefix + number(max);
		}
		return period == null ? amounts : amounts + " / " + unit(period);
	}

	private static String unit(SalaryPeriod period) {
		return switch (period) {
			case YEAR -> "year";
			case HOUR -> "hour";
		};
	}

	private static String number(int amount) {
		return NumberFormat.getIntegerInstance(Locale.US).format(amount);
	}

}
