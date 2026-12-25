package io.github.sssjack.mcpguard.spi;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;

import java.util.Collections;
import java.util.List;

/**
 * Human-in-the-loop confirmation for write tools.
 * A write call is stored as pending and only executed after approval.
 *
 * <p><b>Contract for implementations</b> (the dispatcher relies on all of these):</p>
 * <ul>
 *   <li>All methods must be thread-safe.</li>
 *   <li>{@link #request} must enforce its capacity cap atomically: concurrent
 *       requests must never store more than the cap.</li>
 *   <li>{@link #approve} must atomically remove-and-return the pending call:
 *       for a given id, exactly one concurrent caller may receive a non-null
 *       result; every other caller (and any later call) must get {@code null}.
 *       This is what guarantees a confirmed write executes at most once.</li>
 *   <li>{@link #reject} must atomically remove the pending call and report
 *       whether this caller was the one that removed it.</li>
 *   <li>Stored arguments must be deep-copied on the way in and on the way out
 *       ({@link PendingCall} already deep-copies), so neither the caller nor a
 *       reader of {@link #peek}/{@link #listPending} can mutate the stored call.</li>
 *   <li>Expired entries must not be returned by {@link #peek}, {@link #approve},
 *       {@link #reject} or {@link #listPending}.</li>
 * </ul>
 */
public interface McpConfirmationService {
    Confirmation request(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments);
    /** Atomically remove and return the pending call, or null if unknown/already handled/expired. */
    PendingCall approve(String confirmationId);
    /** Atomically remove the pending call; true iff this call removed it. */
    boolean reject(String confirmationId);
    /** Inspect a pending call before approving (human must see tool + arguments). Does not remove it. */
    PendingCall peek(String confirmationId);
    /**
     * All currently pending calls (for the approver's todo list). Entries should
     * carry their confirmation id and creation/expiry times. Default: unsupported,
     * returns an empty list.
     */
    default List<PendingCall> listPending() { return Collections.emptyList(); }

    final class Confirmation {
        private final String id; private final String status;
        public Confirmation(String id, String status) { this.id = id; this.status = status; }
        public String getId() { return id; }
        public String getStatus() { return status; }
    }
    final class PendingCall {
        private final String confirmationId;
        private final McpPrincipal principal; private final McpToolDefinition tool; private final JsonNode arguments;
        private final long createdAtMillis; private final long expiresAtMillis;
        public PendingCall(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments) {
            this(null, principal, tool, arguments, 0L, 0L);
        }
        public PendingCall(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments,
                           long createdAtMillis, long expiresAtMillis) {
            this(null, principal, tool, arguments, createdAtMillis, expiresAtMillis);
        }
        public PendingCall(String confirmationId, McpPrincipal principal, McpToolDefinition tool, JsonNode arguments,
                           long createdAtMillis, long expiresAtMillis) {
            this.confirmationId = confirmationId;
            this.principal = principal; this.tool = tool;
            this.arguments = arguments == null ? null : arguments.deepCopy();
            this.createdAtMillis = createdAtMillis; this.expiresAtMillis = expiresAtMillis;
        }
        public String getConfirmationId() { return confirmationId; }
        public McpPrincipal getPrincipal() { return principal; }
        public McpToolDefinition getTool() { return tool; }
        /** Deep copy: mutating the returned node never affects the stored call. */
        public JsonNode getArguments() { return arguments == null ? null : arguments.deepCopy(); }
        /** Epoch millis when the call was parked, or 0 if the implementation does not track it. */
        public long getCreatedAtMillis() { return createdAtMillis; }
        /** Epoch millis when the call expires, or 0 if the implementation does not track it. */
        public long getExpiresAtMillis() { return expiresAtMillis; }
    }
}
