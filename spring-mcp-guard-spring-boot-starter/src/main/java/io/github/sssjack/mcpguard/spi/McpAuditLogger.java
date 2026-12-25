package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpAuditEvent;

/** Audit SPI: every tools/call outcome is recorded. Replace with DB/ELK implementation as needed. */
public interface McpAuditLogger {
    void log(McpAuditEvent event);
}
