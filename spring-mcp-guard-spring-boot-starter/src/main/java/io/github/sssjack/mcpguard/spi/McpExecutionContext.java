package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;

/**
 * Hook to (re)establish request-scoped execution context around a tool call.
 *
 * <p><b>Warning:</b> context your web layer normally keeps in a {@code ThreadLocal}
 * (logged-in user, tenant id, data-scope, MDC, ...) is <em>not</em> automatically
 * present when a tool runs. Read-only tools run on the MCP request thread, but a
 * confirmed write tool runs later, on the <em>approver's</em> request thread —
 * whatever ThreadLocal state exists there belongs to the approver, not to the
 * person who requested the call. If your business methods read such state,
 * implement this SPI to install it from the supplied principal before execution
 * and clear it in {@link #after()}.</p>
 *
 * <p>For a confirmed write call, {@code principal} is the <em>requester</em>
 * (the identity the call was made under), not the approver. {@link #after()}
 * is always invoked in a {@code finally} block, even if {@link #before} or the
 * tool itself throws, so implementations must make {@code after()} safe to call
 * after a partially-completed {@code before()}.</p>
 */
public interface McpExecutionContext {
    default void before(McpPrincipal principal, McpToolDefinition tool) { }
    default void after() { }
}
