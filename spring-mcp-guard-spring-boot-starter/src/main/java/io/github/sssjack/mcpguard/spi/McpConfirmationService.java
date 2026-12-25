package io.github.sssjack.mcpguard.spi;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;

/**
 * Human-in-the-loop confirmation for write tools.
 * A write call is stored as pending and only executed after approval.
 */
public interface McpConfirmationService {
    Confirmation request(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments);
    /** Approve and return the pending call, or null if unknown/already handled. */
    PendingCall approve(String confirmationId);
    boolean reject(String confirmationId);
    /** Inspect a pending call before approving (human must see tool + arguments). */
    PendingCall peek(String confirmationId);

    final class Confirmation {
        private final String id; private final String status;
        public Confirmation(String id, String status) { this.id = id; this.status = status; }
        public String getId() { return id; }
        public String getStatus() { return status; }
    }
    final class PendingCall {
        private final McpPrincipal principal; private final McpToolDefinition tool; private final JsonNode arguments;
        public PendingCall(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments) {
            this.principal = principal; this.tool = tool; this.arguments = arguments;
        }
        public McpPrincipal getPrincipal() { return principal; }
        public McpToolDefinition getTool() { return tool; }
        public JsonNode getArguments() { return arguments; }
    }
}
