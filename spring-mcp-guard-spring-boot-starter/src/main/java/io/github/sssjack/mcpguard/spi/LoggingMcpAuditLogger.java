package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpAuditEvent;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

public class LoggingMcpAuditLogger implements McpAuditLogger {
    private static final Log LOG = LogFactory.getLog(LoggingMcpAuditLogger.class);
    @Override public void log(McpAuditEvent event) { LOG.info(event.toString()); }
}
