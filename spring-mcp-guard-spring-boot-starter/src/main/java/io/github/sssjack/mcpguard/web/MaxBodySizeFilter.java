package io.github.sssjack.mcpguard.web;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ReadListener;
import javax.servlet.ServletException;
import javax.servlet.ServletInputStream;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;

/**
 * Caps the request body size on MCP endpoints (default 256 KB,
 * {@code spring.mcp.guard.max-body-bytes}). A declared Content-Length over the
 * cap is rejected up front; otherwise a counting input stream enforces the cap
 * while reading (chunked bodies included). Oversize requests get
 * {@code 413} with a JSON {@code {error, hint}} body.
 */
public class MaxBodySizeFilter implements Filter {
    private final long maxBodyBytes;

    public MaxBodySizeFilter(long maxBodyBytes) {
        this.maxBodyBytes = maxBodyBytes;
    }

    @Override public void init(FilterConfig filterConfig) { }
    @Override public void destroy() { }

    @Override public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (maxBodyBytes <= 0 || !(request instanceof HttpServletRequest)
                || !(response instanceof HttpServletResponse)) {
            chain.doFilter(request, response);
            return;
        }
        HttpServletRequest http = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        if (http.getContentLengthLong() > maxBodyBytes) {
            writeTooLarge(httpResponse);
            return;
        }
        try {
            chain.doFilter(new LimitedRequest(http, maxBodyBytes), response);
        } catch (ServletException | IOException | RuntimeException e) {
            if (isBodyTooLarge(e) && !httpResponse.isCommitted()) {
                httpResponse.reset();
                writeTooLarge(httpResponse);
                return;
            }
            throw e;
        }
    }

    private boolean isBodyTooLarge(Throwable t) {
        while (t != null) {
            if (t instanceof BodyTooLargeException) return true;
            t = t.getCause();
        }
        return false;
    }
    private void writeTooLarge(HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"request body too large\",\"hint\":\"keep the JSON body under "
                + maxBodyBytes + " bytes (spring.mcp.guard.max-body-bytes)\"}");
    }

    /** Thrown by the counting stream once the cap is exceeded. */
    public static class BodyTooLargeException extends IOException {
        public BodyTooLargeException(long maxBodyBytes) {
            super("request body exceeds " + maxBodyBytes + " bytes");
        }
    }

    private static final class LimitedRequest extends HttpServletRequestWrapper {
        private final long maxBodyBytes;
        private ServletInputStream stream;
        private BufferedReader reader;
        LimitedRequest(HttpServletRequest request, long maxBodyBytes) {
            super(request);
            this.maxBodyBytes = maxBodyBytes;
        }
        @Override public ServletInputStream getInputStream() throws IOException {
            if (stream == null) stream = new LimitedStream(super.getInputStream(), maxBodyBytes);
            return stream;
        }
        @Override public BufferedReader getReader() throws IOException {
            if (reader == null) {
                String encoding = getCharacterEncoding();
                reader = new BufferedReader(new InputStreamReader(getInputStream(),
                        encoding == null ? Charset.forName("UTF-8") : Charset.forName(encoding)));
            }
            return reader;
        }
    }

    private static final class LimitedStream extends ServletInputStream {
        private final ServletInputStream delegate;
        private final long maxBodyBytes;
        private long count;
        LimitedStream(ServletInputStream delegate, long maxBodyBytes) {
            this.delegate = delegate;
            this.maxBodyBytes = maxBodyBytes;
        }
        private int counted(int read) throws IOException {
            if (read > 0) {
                count += read;
                if (count > maxBodyBytes) throw new BodyTooLargeException(maxBodyBytes);
            }
            return read;
        }
        @Override public int read() throws IOException {
            int b = delegate.read();
            if (b >= 0) counted(1);
            return b;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            return counted(delegate.read(b, off, len));
        }
        @Override public boolean isFinished() { return delegate.isFinished(); }
        @Override public boolean isReady() { return delegate.isReady(); }
        @Override public void setReadListener(ReadListener readListener) { delegate.setReadListener(readListener); }
    }
}
