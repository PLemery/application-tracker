package dev.parkerlemery.tracker.resumes;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.common.HttpUrl;

/** {@code fileUrl} is a link (e.g. Google Drive); file upload is out of scope for M1. */
public record ResumeRequest(@NotBlank @Size(max = 100) String label, @HttpUrl @Size(max = 2000) String fileUrl) {
}
