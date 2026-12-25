package io.github.sssjack.mcpguard.spi;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;

/** Deny anonymous callers; otherwise require the tool's declared permission. */
public class DefaultMcpPermissionChecker implements McpPermissionChecker {
    @Override
    public boolean isAllowed(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments) {
        return principal != null && principal.isAuthenticated() && tool.getPermission() != null && !tool.getPermission().isEmpty() && principal.hasPermission(tool.getPermission());
    }
}
