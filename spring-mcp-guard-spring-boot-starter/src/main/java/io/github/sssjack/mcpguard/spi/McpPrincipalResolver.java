package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpPrincipal;

import javax.servlet.http.HttpServletRequest;

/**
 * Resolves the caller identity. The default header-based resolver is for demos
 * behind a trusted gateway only; in production replace it with one backed by
 * your existing login session / Sa-Token / Spring Security context.
 * Note: javax.servlet on Boot 2.7; on Boot 3 the servlet API moved to jakarta.*
 * and this interface needs the jakarta type (see README compatibility notes).
 */
public interface McpPrincipalResolver {
    McpPrincipal resolve(HttpServletRequest request);
}
