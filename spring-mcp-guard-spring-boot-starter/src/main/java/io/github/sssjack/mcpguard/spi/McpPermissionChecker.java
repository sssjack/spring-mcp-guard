package io.github.sssjack.mcpguard.spi;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;

/**
 * Permission SPI. Replace the default bean to reuse your existing RBAC
 * (Sa-Token / Shiro / Spring Security / RuoYi data-scope, ...).
 * Implementations may also enforce data-scope rules based on arguments.
 */
public interface McpPermissionChecker {
    boolean isAllowed(McpPrincipal principal, McpToolDefinition tool, JsonNode arguments);
}
