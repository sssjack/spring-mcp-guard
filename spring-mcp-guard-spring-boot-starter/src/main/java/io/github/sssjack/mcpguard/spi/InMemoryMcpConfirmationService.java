package io.github.sssjack.mcpguard.spi;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Default in-memory confirmation store with TTL and capacity cap. Replace with DB-backed bean in production. */
public class InMemoryMcpConfirmationService implements McpConfirmationService {
    static final long TTL_MILLIS = 10 * 60 * 1000L;
    static final int MAX_PENDING = 1000;
    private final ConcurrentMap<String, PendingCall> pending = new ConcurrentHashMap<String, PendingCall>();
    private final ConcurrentMap<String, Long> createdAt = new ConcurrentHashMap<String, Long>();

    @Override public Confirmation request(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments) {
        purgeExpired();
        if (pending.size() >= MAX_PENDING) throw new IllegalStateException("Too many pending confirmations");
        String id = UUID.randomUUID().toString();
        pending.put(id, new PendingCall(principal, tool, arguments == null ? null : arguments.deepCopy()));
        createdAt.put(id, System.currentTimeMillis());
        return new Confirmation(id, "pending");
    }
    @Override public PendingCall peek(String confirmationId) {
        purgeExpired();
        return pending.get(confirmationId);
    }
    @Override public PendingCall approve(String confirmationId) {
        purgeExpired();
        createdAt.remove(confirmationId);
        return pending.remove(confirmationId);
    }
    @Override public boolean reject(String confirmationId) {
        createdAt.remove(confirmationId);
        return pending.remove(confirmationId) != null;
    }
    private void purgeExpired() {
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<String, Long> e : createdAt.entrySet()) {
            if (now - e.getValue() > TTL_MILLIS) { createdAt.remove(e.getKey()); pending.remove(e.getKey()); }
        }
    }
    public int pendingCount() { purgeExpired(); return pending.size(); }
}
