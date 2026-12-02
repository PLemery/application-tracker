package dev.parkerlemery.tracker.common;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Caps JSON API request bodies at {@value #MAX_BYTES} bytes. A declared {@code Content-Length}
 * over the cap gets a 413 ProblemDetail before anything reads the body; a body without one
 * (chunked) is read through a counting stream that throws {@link TooLargeException} past the cap,
 * which {@link ApiExceptionHandler} turns into the same 413. Not a bean: it is added to the API
 * security chain only, so it never runs for the pages.
 */
public class ApiRequestSizeFilter extends OncePerRequestFilter {

	public static final int MAX_BYTES = 1024 * 1024;

	static final String DETAIL = "The request body is too large. The limit is 1 MB.";

	private static final String BODY = """
			{"type":"about:blank","title":"Content Too Large","status":413,"detail":"%s"}""".formatted(DETAIL);

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (request.getContentLengthLong() > MAX_BYTES) {
			response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
			response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
			response.getWriter().write(BODY);
			return;
		}
		chain.doFilter(new BoundedRequest(request), response);
	}

	/** Thrown while reading a body that turns out to be over the cap. */
	public static class TooLargeException extends IOException {

		TooLargeException() {
			super(DETAIL);
		}

	}

	private static final class BoundedRequest extends HttpServletRequestWrapper {

		private ServletInputStream stream;

		private BufferedReader reader;

		BoundedRequest(HttpServletRequest request) {
			super(request);
		}

		@Override
		public ServletInputStream getInputStream() throws IOException {
			if (reader != null) {
				throw new IllegalStateException("getReader() has already been called for this request");
			}
			return boundedStream();
		}

		/** Decodes the bounded stream, so the cap holds however the body is read. */
		@Override
		public BufferedReader getReader() throws IOException {
			if (reader == null) {
				if (stream != null) {
					throw new IllegalStateException("getInputStream() has already been called for this request");
				}
				String encoding = getCharacterEncoding();
				Charset charset = encoding == null ? StandardCharsets.ISO_8859_1 : Charset.forName(encoding);
				reader = new BufferedReader(new InputStreamReader(boundedStream(), charset));
			}
			return reader;
		}

		private ServletInputStream boundedStream() throws IOException {
			if (stream == null) {
				stream = new BoundedInputStream(super.getInputStream());
			}
			return stream;
		}

	}

	private static final class BoundedInputStream extends ServletInputStream {

		private final ServletInputStream delegate;

		private long read;

		BoundedInputStream(ServletInputStream delegate) {
			this.delegate = delegate;
		}

		@Override
		public int read() throws IOException {
			int b = delegate.read();
			if (b != -1) {
				count(1);
			}
			return b;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			int n = delegate.read(buffer, offset, length);
			if (n > 0) {
				count(n);
			}
			return n;
		}

		private void count(int n) throws TooLargeException {
			read += n;
			if (read > MAX_BYTES) {
				throw new TooLargeException();
			}
		}

		@Override
		public boolean isFinished() {
			return delegate.isFinished();
		}

		@Override
		public boolean isReady() {
			return delegate.isReady();
		}

		@Override
		public void setReadListener(ReadListener listener) {
			delegate.setReadListener(listener);
		}

	}

}
