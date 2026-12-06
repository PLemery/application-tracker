package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.Writer;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.servlet.FilterChain;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;

/** The filter alone, including a body with no declared length (chunked), which MockMvc can't send. */
class ApiRequestSizeFilterTest {

	private final ApiRequestSizeFilter filter = new ApiRequestSizeFilter();

	/** A request whose body has no {@code Content-Length}, like a chunked upload. */
	private static MockHttpServletRequest chunked(int bytes) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/applications") {

			@Override
			public int getContentLength() {
				return -1;
			}

			@Override
			public long getContentLengthLong() {
				return -1;
			}

		};
		request.setContent(new byte[bytes]);
		return request;
	}

	@Test
	void declaredLengthOverTheCapIs413WithoutCallingTheChain() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/applications");
		request.setContent(new byte[ApiRequestSizeFilter.MAX_BYTES + 1]);
		MockHttpServletResponse response = new MockHttpServletResponse();
		AtomicBoolean called = new AtomicBoolean();

		filter.doFilter(request, response, (req, res) -> called.set(true));

		assertThat(called).isFalse();
		assertThat(response.getStatus()).isEqualTo(413);
		assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		assertThat(response.getContentAsString()).contains("\"status\":413").contains(ApiRequestSizeFilter.DETAIL);
	}

	@Test
	void chunkedBodyOverTheCapFailsWhileReading() {
		FilterChain readAll = (req, res) -> req.getInputStream().readAllBytes();

		assertThatThrownBy(() -> filter.doFilter(chunked(ApiRequestSizeFilter.MAX_BYTES + 1),
				new MockHttpServletResponse(), readAll))
			.isInstanceOf(ApiRequestSizeFilter.TooLargeException.class);
	}

	@Test
	void chunkedBodyOverTheCapFailsWhenReadThroughTheReaderToo() {
		FilterChain readAll = (req, res) -> req.getReader().transferTo(Writer.nullWriter());

		assertThatThrownBy(() -> filter.doFilter(chunked(ApiRequestSizeFilter.MAX_BYTES + 1),
				new MockHttpServletResponse(), readAll))
			.isInstanceOf(ApiRequestSizeFilter.TooLargeException.class);
	}

	@Test
	void bodiesUpToTheCapPassThroughWhole() throws Exception {
		byte[][] seen = new byte[1][];
		FilterChain readAll = (req, res) -> seen[0] = req.getInputStream().readAllBytes();

		filter.doFilter(chunked(ApiRequestSizeFilter.MAX_BYTES), new MockHttpServletResponse(), readAll);

		assertThat(seen[0]).hasSize(ApiRequestSizeFilter.MAX_BYTES);
	}

	@Test
	void tooLargeWhileReadingBecomes413ProblemDetail() {
		HttpMessageNotReadableException ex = new HttpMessageNotReadableException("I/O error",
				new ApiRequestSizeFilter.TooLargeException(), new MockHttpInputMessage(new byte[0]));

		ResponseEntity<Object> response = new ApiExceptionHandler().handleHttpMessageNotReadable(ex,
				new HttpHeaders(), HttpStatus.BAD_REQUEST, new ServletWebRequest(new MockHttpServletRequest()));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
		assertThat(((ProblemDetail) response.getBody()).getDetail()).isEqualTo(ApiRequestSizeFilter.DETAIL);
	}

}
