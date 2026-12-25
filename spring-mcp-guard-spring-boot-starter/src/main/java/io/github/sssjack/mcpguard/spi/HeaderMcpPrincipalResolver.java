package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpPrincipal;

import javax.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.Set;

/**
 * Demo/gateway resolver: X-Mcp-Principal + comma-separated X-Mcp-Permissions.
 * Only trust these headers when a gateway you control sets them after auth.
 */
public class HeaderMcpPrincipalResolver implements McpPrincipalResolver {
    @Override public McpPrincipal resolve(HttpServletRequest request) {
        String id = request.getHeader("X-Mcp-Principal");
        String perms = request.getHeader("X-Mcp-Permissions");
        Set<String> set = new HashSet<String>();
        if (perms != null) {
            for (String p : perms.split(",")) { if (!p.trim().isEmpty()) set.add(p.trim()); }
        }
        return new McpPrincipal(id, set);
    }
}
