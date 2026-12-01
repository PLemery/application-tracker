package dev.parkerlemery.tracker.applications;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import dev.parkerlemery.tracker.common.CurrentUserId;

/** The applications pages. The list takes the same query parameters as the list API. */
@Controller
@RequestMapping("/applications")
class ApplicationPageController {

	static final String HX_REQUEST = "HX-Request";

	static final String HX_HISTORY_RESTORE = "HX-History-Restore-Request";

	private final ApplicationQueryRepository queries;

	ApplicationPageController(ApplicationQueryRepository queries) {
		this.queries = queries;
	}

	/**
	 * Full page, or only the {@code results} fragment for an htmx request. An htmx history restore
	 * replaces the whole body, so it gets the full page.
	 */
	@GetMapping
	String list(@CurrentUserId long userId, ApplicationSearchParams params, HttpServletRequest request,
			HttpServletResponse response, Model model) {
		ApplicationSearch search = params.toSearch();
		ApplicationPage results = queries.search(userId, search);
		Map<ApplicationStatus, Long> counts = queries.countByStatus(userId);
		long totalForUser = counts.values().stream().mapToLong(Long::longValue).sum();

		model.addAttribute("search", search);
		model.addAttribute("results", results);
		model.addAttribute("counts", counts);
		model.addAttribute("totalForUser", totalForUser);
		model.addAttribute("filtered", !search.statuses().isEmpty() || search.hasText());
		model.addAttribute("totalPages", Math.max(1, (results.total() + search.size() - 1) / search.size()));
		model.addAttribute("links", new ListLinks(search));
		model.addAttribute("statuses", ApplicationStatus.values());
		model.addAttribute("sorts", ApplicationSort.values());

		// The same URL serves a fragment and a page: caches must key on the header.
		response.addHeader(HttpHeaders.VARY, HX_REQUEST);
		boolean fragment = "true".equals(request.getHeader(HX_REQUEST))
				&& !"true".equals(request.getHeader(HX_HISTORY_RESTORE));
		return fragment ? "applications/list :: results" : "applications/list";
	}

	/** Builds list URLs that keep the current filters ({@code status}, {@code q}, {@code sort}, size). */
	public record ListLinks(ApplicationSearch search) {

		/** The current filters on another page. */
		public String page(int page) {
			return url(search.statuses(), page);
		}

		/** The current text and sort, filtered to one status ({@code null} means all), from page 1. */
		public String status(ApplicationStatus status) {
			return url(status == null ? Set.of() : Set.of(status), 0);
		}

		/** The page size when it is not the default, so forms and links carry it along; else null. */
		public Integer customSize() {
			return search.size() == ApplicationSearch.DEFAULT_SIZE ? null : search.size();
		}

		private String url(Set<ApplicationStatus> statuses, int page) {
			StringJoiner query = new StringJoiner("&");
			statuses.stream().map(Enum::name).sorted().forEach(name -> query.add("status=" + name));
			if (search.hasText()) {
				query.add("q=" + URLEncoder.encode(search.q(), StandardCharsets.UTF_8));
			}
			query.add("sort=" + search.sort().name());
			if (customSize() != null) {
				query.add("size=" + customSize());
			}
			if (page > 0) {
				query.add("page=" + page);
			}
			return "/applications?" + query;
		}

	}

}
