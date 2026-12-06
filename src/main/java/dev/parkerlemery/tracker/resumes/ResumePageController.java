package dev.parkerlemery.tracker.resumes;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Validator;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.DemoLimits;
import dev.parkerlemery.tracker.common.CurrentUserId;
import dev.parkerlemery.tracker.common.FormErrors;
import dev.parkerlemery.tracker.common.HtmxRedirects;

/**
 * The resumes page: the list with application counts, and an add form that re-renders with field
 * errors (status 200), a duplicate label included. Deleting a resume keeps its applications; the
 * database unlinks them ({@code ON DELETE SET NULL}).
 */
@Controller
@RequestMapping("/resumes")
class ResumePageController {

	static final String ADDED = "Resume added";

	static final String DELETED = "Resume deleted";

	private static final String FORM = "resumeForm";

	private final ResumeService resumes;

	private final Validator validator;

	ResumePageController(ResumeService resumes, Validator validator) {
		this.resumes = resumes;
		this.validator = validator;
	}

	@GetMapping
	String list(@CurrentUserId long userId, Model model) {
		return show(userId, new ResumeForm(), model);
	}

	@PostMapping
	String create(@CurrentUserId long userId, @ModelAttribute(FORM) ResumeForm form, BindingResult binding,
			Model model, RedirectAttributes redirect) {
		ResumeRequest request = form.toRequest();
		FormErrors.reject(validator.validate(request), binding);
		if (!binding.hasErrors()) {
			try {
				resumes.create(userId, request);
				redirect.addFlashAttribute("message", ADDED);
				return "redirect:/resumes";
			}
			catch (ConflictException ex) {
				if (DemoLimits.LIMIT_REACHED.equals(ex.getMessage())) {
					redirect.addFlashAttribute("error", ex.getMessage());
					return "redirect:/resumes";
				}
				// Otherwise it's a duplicate label.
				binding.rejectValue("label", "label.duplicate", ex.getMessage());
			}
		}
		return show(userId, form, model);
	}

	/** The confirm-guarded button: see {@link HtmxRedirects#withFlash}. */
	@PostMapping("/{id}/delete")
	ResponseEntity<Void> delete(@CurrentUserId long userId, @PathVariable long id, HttpServletRequest request,
			HttpServletResponse response) {
		resumes.delete(userId, id);
		return HtmxRedirects.withFlash(request, response, "/resumes", DELETED);
	}

	private String show(long userId, ResumeForm form, Model model) {
		model.addAttribute(FORM, form);
		model.addAttribute("resumes", resumes.list(userId));
		return "resumes";
	}

}
