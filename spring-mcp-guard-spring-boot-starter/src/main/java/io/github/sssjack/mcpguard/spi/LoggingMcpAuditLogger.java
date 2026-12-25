package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpAuditEvent;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * Default audit logger: writes one structured line per event (level by outcome:
 * DENIED/REJECTED/RATE_LIMITED = WARN, ERROR = ERROR, everything else INFO) and
 * keeps the most recent {@value #BUFFER_CAPACITY} events in an in-memory ring
 * buffer so {@code GET /mcp/audit} can serve them. The buffer is per-instance
 * and lost on restart; replace this bean with a DB/ELK implementation for a
 * durable audit trail (the audit endpoint then serves nothing).
 */
public class LoggingMcpAuditLogger implements McpAuditLogger {
    private static final Log LOG = LogFactory.getLog(LoggingMcpAuditLogger.class);
    static final int BUFFER_CAPACITY = 500;
    private final Deque<McpAuditEvent> buffer = new ArrayDeque<McpAuditEvent>();

    @Override public void log(McpAuditEvent event) {
        if (event == null) return;
        synchronized (buffer) {
            buffer.addLast(event);
            while (buffer.size() > BUFFER_CAPACITY) buffer.removeFirst();
        }
        String line = "mcp-audit " + event.toString();
        McpAuditEvent.Outcome outcome = event.getOutcome();
        if (outcome == McpAuditEvent.Outcome.ERROR) LOG.error(line);
        else if (outcome == McpAuditEvent.Outcome.DENIED || outcome == McpAuditEvent.Outcome.REJECTED
                || outcome == McpAuditEvent.Outcome.RATE_LIMITED) LOG.warn(line);
        else LOG.info(line);
    }

    /** The most recent {@code limit} events, oldest first. */
    public List<McpAuditEvent> recent(int limit) {
        if (limit <= 0) return Collections.emptyList();
        synchronized (buffer) {
            List<McpAuditEvent> all = new ArrayList<McpAuditEvent>(buffer);
            int from = Math.max(0, all.size() - limit);
            return new ArrayList<McpAuditEvent>(all.subList(from, all.size()));
        }
    }
}
