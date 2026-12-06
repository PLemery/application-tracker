package dev.parkerlemery.tracker.support;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Test-only page that renders every {@code layout.html} fragment, so the nav (which needs a
 * logged-in user) is exercised before the real pages exist. Lives in the test source set only.
 */
@Controller
class LayoutProbeController {

	@GetMapping("/test-support/layout")
	String layout(Model model) {
		model.addAttribute("message", "Probe flash message");
		model.addAttribute("error", "Probe flash error");
		return "test-support/layout-probe";
	}

}
