package io.github.sssjack.mcpguard.spi;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Default in-memory confirmation store with TTL and capacity cap.
 * All operations are serialised on one lock so the capacity check and the
 * approve/reject removal are atomic. Replace with a DB-backed bean in production
 * (and when running more than one instance).
 */
public class InMemoryMcpConfirmationService implements McpConfirmationService {
    static final long TTL_MILLIS = 10 * 60 * 1000L;
    static final int MAX_PENDING = 1000;
    private final Clock clock;
    private final long ttlMillis;
    private final int maxPending;
    private final Object lock = new Object();
    private final Map<String, PendingCall> pending = new LinkedHashMap<String, PendingCall>();

    public InMemoryMcpConfirmationService() { this(Clock.systemUTC(), TTL_MILLIS, MAX_PENDING); }
    public InMemoryMcpConfirmationService(Clock clock) { this(clock, TTL_MILLIS, MAX_PENDING); }
    public InMemoryMcpConfirmationService(Clock clock, long ttlMillis, int maxPending) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.ttlMillis = ttlMillis;
        this.maxPending = maxPending;
    }

    @Override public Confirmation request(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments) {
        synchronized (lock) {
            purgeExpired();
            if (pending.size() >= maxPending) throw new IllegalStateException("Too many pending confirmations");
            String id = UUID.randomUUID().toString();
            long now = clock.millis();
            pending.put(id, new PendingCall(id, principal, tool, arguments, now, now + ttlMillis));
            return new Confirmation(id, "pending");
        }
    }
    @Override public PendingCall peek(String confirmationId) {
        synchronized (lock) {
            purgeExpired();
            PendingCall call = confirmationId == null ? null : pending.get(confirmationId);
            return call == null ? null : copy(call);
        }
    }
    @Override public PendingCall approve(String confirmationId) {
        synchronized (lock) {
            purgeExpired();
            PendingCall call = confirmationId == null ? null : pending.remove(confirmationId);
            return call == null ? null : copy(call);
        }
    }
    @Override public boolean reject(String confirmationId) {
        synchronized (lock) {
            purgeExpired();
            return confirmationId != null && pending.remove(confirmationId) != null;
        }
    }
    @Override public List<PendingCall> listPending() {
        synchronized (lock) {
            purgeExpired();
            List<PendingCall> out = new ArrayList<PendingCall>(pending.size());
            for (PendingCall call : pending.values()) out.add(copy(call));
            return out;
        }
    }
    public int pendingCount() {
        synchronized (lock) { purgeExpired(); return pending.size(); }
    }
    private PendingCall copy(PendingCall call) {
        return new PendingCall(call.getConfirmationId(), call.getPrincipal(), call.getTool(),
                call.getArguments(), call.getCreatedAtMillis(), call.getExpiresAtMillis());
    }
    /** Caller must hold {@link #lock}. */
    private void purgeExpired() {
        long now = clock.millis();
        Iterator<Map.Entry<String, PendingCall>> it = pending.entrySet().iterator();
        while (it.hasNext()) {
            if (now > it.next().getValue().getExpiresAtMillis()) it.remove();
        }
    }
}
