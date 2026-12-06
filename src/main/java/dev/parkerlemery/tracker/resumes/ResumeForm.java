package dev.parkerlemery.tracker.resumes;

/** The resumes page's add form; the rules are {@link ResumeRequest}'s. */
public class ResumeForm {

	private String label;

	private String fileUrl;

	ResumeRequest toRequest() {
		return new ResumeRequest(label, fileUrl);
	}

	public String getLabel() {
		return label;
	}

	public void setLabel(String label) {
		this.label = label;
	}

	public String getFileUrl() {
		return fileUrl;
	}

	public void setFileUrl(String fileUrl) {
		this.fileUrl = fileUrl;
	}

}
