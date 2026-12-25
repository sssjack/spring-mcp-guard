package io.github.sssjack.mcpguard.core;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class McpPrincipal {
    private final String id;
    private final Set<String> permissions;
    public McpPrincipal(String id, Set<String> permissions) {
        this.id = id;
        this.permissions = permissions == null ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new HashSet<String>(permissions));
    }
    public static McpPrincipal anonymous() { return new McpPrincipal(null, null); }
    public String getId() { return id; }
    public Set<String> getPermissions() { return permissions; }
    public boolean isAuthenticated() { return id != null && !id.trim().isEmpty(); }
    /** Fail-closed: a null/blank permission is never granted (not even by "*"). */
    public boolean hasPermission(String permission) {
        if (permission == null || permission.trim().isEmpty()) return false;
        return permissions.contains(permission) || permissions.contains("*");
    }
}
