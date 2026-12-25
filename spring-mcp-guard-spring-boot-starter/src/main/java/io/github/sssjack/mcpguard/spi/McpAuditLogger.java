package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpAuditEvent;

/**
 * Audit SPI: every tools/call outcome is recorded. Replace with a DB/ELK
 * implementation as needed.
 *
 * <p>Implementations should not throw. The dispatcher guards every call anyway:
 * a throwing audit logger never breaks a read-only call or an already-executed
 * write, but if the <em>intent</em> audit before a confirmed write fails, the
 * write is not executed and the pending call is kept so it can be retried —
 * an unaudited write must not run.</p>
 */
public interface McpAuditLogger {
    void log(McpAuditEvent event);
}
