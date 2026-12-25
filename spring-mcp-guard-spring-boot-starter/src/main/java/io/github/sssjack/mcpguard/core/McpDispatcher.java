package io.github.sssjack.mcpguard.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.sssjack.mcpguard.spi.LoggingMcpAuditLogger;
import io.github.sssjack.mcpguard.spi.McpAuditLogger;
import io.github.sssjack.mcpguard.spi.McpConfirmationService;
import io.github.sssjack.mcpguard.spi.McpExecutionContext;
import io.github.sssjack.mcpguard.spi.McpPermissionChecker;
import io.github.sssjack.mcpguard.spi.McpPrincipalDirectory;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.nio.charset.Charset;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Minimal MCP protocol layer (JSON-RPC 2.0): initialize / ping / tools/list / tools/call.
 *
 * Why not the official MCP Java SDK? As verified 2026-12-25, io.modelcontextprotocol.sdk:mcp
 * (2.2.1) requires Java 17+, which excludes the Spring Boot 2.7 / Java 8 legacy systems
 * this project targets. This dispatcher therefore implements the protocol subset directly
 * with no SDK dependency; swapping in the SDK for Boot 3 / Java 17 is on the roadmap.
 *
 * <p>Authorisation for confirmation endpoints lives here, not only in the web
 * controller, so any other transport calling these methods gets the same checks:
 * the approver must be authenticated, hold {@code mcp:confirm}, hold the tool's
 * own permission, and differ from the requester.</p>
 */
public class McpDispatcher {
    private static final Log LOG = LogFactory.getLog(McpDispatcher.class);
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    public static final String PROTOCOL_VERSION = "2025-11-25";
    public static final String SERVER_VERSION = "0.2.0";
    public static final String CONFIRM_PERMISSION = "mcp:confirm";
    private static final Set<String> SUPPORTED_PROTOCOLS = Collections.unmodifiableSet(new HashSet<String>(
            Arrays.asList("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")));

    private final McpToolScanner scanner;
    private final McpToolInvoker invoker;
    private final McpPermissionChecker permissionChecker;
    private final McpConfirmationService confirmationService;
    private final McpAuditLogger auditLogger;
    private final ObjectMapper mapper;
    private final McpSchemaGenerator schemaGenerator;
    private final ConcurrentMap<String, ObjectNode> schemaCache = new ConcurrentHashMap<String, ObjectNode>();

    private volatile McpExecutionContext executionContext = new McpExecutionContext() { };
    private volatile McpPrincipalDirectory principalDirectory = new McpPrincipalDirectory() { };
    private volatile Clock clock = Clock.systemUTC();
    private volatile int maxArgumentsBytes = 64 * 1024;
    private volatile int maxArgumentsDepth = 32;
    private volatile int maxResultBytes = 256 * 1024;
    private volatile int rateLimitPerMinute = 300;
    private volatile int rateLimitMaxEntries = 10000;
    private volatile Set<String> disabledTools = Collections.emptySet();
    private final ConcurrentMap<String, long[]> rateWindows = new ConcurrentHashMap<String, long[]>();

    public McpDispatcher(McpToolScanner scanner, McpToolInvoker invoker, McpPermissionChecker permissionChecker,
                         McpConfirmationService confirmationService, McpAuditLogger auditLogger, ObjectMapper mapper) {
        this.scanner = scanner; this.invoker = invoker; this.permissionChecker = permissionChecker;
        this.confirmationService = confirmationService; this.auditLogger = auditLogger;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
        this.schemaGenerator = new McpSchemaGenerator(this.mapper);
    }

    // ---- configuration (wired from spring.mcp.guard.* by auto-configuration) ----
    public void setExecutionContext(McpExecutionContext executionContext) {
        if (executionContext != null) this.executionContext = executionContext;
    }
    public void setPrincipalDirectory(McpPrincipalDirectory principalDirectory) {
        if (principalDirectory != null) this.principalDirectory = principalDirectory;
    }
    public void setClock(Clock clock) { if (clock != null) this.clock = clock; }
    public void setMaxArgumentsBytes(int maxArgumentsBytes) { this.maxArgumentsBytes = maxArgumentsBytes; }
    public void setMaxArgumentsDepth(int maxArgumentsDepth) { this.maxArgumentsDepth = maxArgumentsDepth; }
    public void setMaxResultBytes(int maxResultBytes) { this.maxResultBytes = maxResultBytes; }
    /** Fixed-window limit per principal+tool per minute; 0 or negative disables it. */
    public void setRateLimitPerMinute(int rateLimitPerMinute) { this.rateLimitPerMinute = rateLimitPerMinute; }
    void setRateLimitMaxEntries(int rateLimitMaxEntries) { this.rateLimitMaxEntries = rateLimitMaxEntries; }
    public void setDisabledTools(Collection<String> disabledTools) {
        Set<String> set = new HashSet<String>();
        if (disabledTools != null) {
            for (String name : disabledTools) {
                if (name != null && !name.trim().isEmpty()) set.add(name.trim());
            }
        }
        this.disabledTools = Collections.unmodifiableSet(set);
    }
    public void setDisabledTools(String commaSeparated) {
        setDisabledTools(commaSeparated == null ? null : Arrays.asList(commaSeparated.split(",")));
    }
    public boolean isDisabled(String toolName) { return toolName != null && disabledTools.contains(toolName); }

    /** Returns the JSON-RPC response, or null for notifications. */
    public ObjectNode handle(JsonNode request, McpPrincipal principal) {
        if (request == null || request.isNull() || !request.isObject()) {
            String message = request != null && request.isArray()
                    ? "Invalid Request: batch requests are not supported"
                    : "Invalid Request: request must be a JSON object";
            return error(null, -32600, message);
        }
        JsonNode id = request.get("id");
        String method = request.path("method").asText("");
        if (id == null) return null; // notification
        try {
            JsonNode jsonrpc = request.get("jsonrpc");
            if (jsonrpc != null && !"2.0".equals(jsonrpc.asText())) {
                return error(id, -32600, "Invalid Request: jsonrpc must be \"2.0\"");
            }
            if (method.isEmpty()) return error(id, -32600, "Invalid Request: method is required");
            if ("initialize".equals(method)) return result(id, initializeResult(request.path("params")));
            if ("ping".equals(method)) return result(id, mapper.createObjectNode());
            if ("tools/list".equals(method)) return result(id, toolsList(principal));
            if ("tools/call".equals(method)) return result(id, toolsCall(request.path("params"), principal));
            return error(id, -32601, "Method not found: " + method);
        } catch (Exception e) {
            LOG.error("spring-mcp-guard: unhandled error handling MCP method '" + method + "'", e);
            return error(id, -32603, "Internal error");
        }
    }

    private ObjectNode initializeResult(JsonNode params) {
        String requested = params == null ? null : params.path("protocolVersion").asText(null);
        ObjectNode r = mapper.createObjectNode();
        r.put("protocolVersion", requested != null && SUPPORTED_PROTOCOLS.contains(requested)
                ? requested : PROTOCOL_VERSION);
        r.putObject("capabilities").putObject("tools");
        ObjectNode info = r.putObject("serverInfo");
        info.put("name", "spring-mcp-guard");
        info.put("version", SERVER_VERSION);
        return r;
    }

    /** Only tools the caller is permitted to use (and that are not disabled) are listed. */
    private ObjectNode toolsList(McpPrincipal principal) {
        ObjectNode r = mapper.createObjectNode();
        ArrayNode arr = r.putArray("tools");
        for (McpToolDefinition tool : scanner.getTools()) {
            if (isDisabled(tool.getName())) continue;
            if (!permissionChecker.isAllowed(principal, tool, null)) continue;
            ObjectNode t = arr.addObject();
            t.put("name", tool.getName());
            t.put("description", tool.getDescription());
            t.set("inputSchema", inputSchema(tool));
            ObjectNode ann = t.putObject("annotations");
            ann.put("readOnlyHint", tool.isReadOnly());
            ann.put("destructiveHint", !tool.isReadOnly() && tool.isDestructive());
            ann.put("idempotentHint", tool.isReadOnly() || tool.isIdempotent());
        }
        return r;
    }

    /** Schemas are generated once per tool and deep-copied on the way out. */
    private ObjectNode inputSchema(McpToolDefinition tool) {
        ObjectNode cached = schemaCache.get(tool.getName());
        if (cached == null) {
            cached = schemaGenerator.inputSchema(tool);
            ObjectNode previous = schemaCache.putIfAbsent(tool.getName(), cached);
            if (previous != null) cached = previous;
        }
        return cached.deepCopy();
    }

    private ObjectNode toolsCall(JsonNode params, McpPrincipal principal) {
        String name = params == null ? "" : params.path("name").asText("");
        JsonNode arguments = params == null ? null : params.get("arguments");
        McpToolDefinition tool = scanner.getTool(name);
        if (tool == null || isDisabled(name) || !permissionChecker.isAllowed(principal, tool, arguments)) {
            // Same generic error either way: no tool-name enumeration oracle.
            audit(principal, sanitize(name), tool != null && tool.isReadOnly(),
                    McpAuditEvent.Outcome.DENIED, "denied");
            return toolError("Tool not available");
        }
        if (arguments == null || arguments.isNull()) arguments = mapper.createObjectNode();
        String sizeProblem = argumentsSizeProblem(arguments);
        if (sizeProblem != null) {
            audit(principal, name, tool.isReadOnly(), McpAuditEvent.Outcome.DENIED, sizeProblem);
            return toolError("Arguments rejected: " + sizeProblem);
        }
        if (!tryAcquireRate(principal, name)) {
            audit(principal, name, tool.isReadOnly(), McpAuditEvent.Outcome.RATE_LIMITED,
                    "rate limit " + rateLimitPerMinute + "/min exceeded");
            return toolError("Rate limit exceeded for tool " + name + "; retry later");
        }
        // Validate (convert only) before anything is parked or executed, so a
        // malformed write call never creates a pending confirmation.
        Object[] converted;
        try {
            converted = invoker.validate(tool, arguments);
        } catch (IllegalArgumentException e) {
            audit(principal, name, tool.isReadOnly(), McpAuditEvent.Outcome.DENIED,
                    "validation failed: " + e.getMessage());
            return toolError(e.getMessage());
        }
        if (!tool.isReadOnly()) {
            McpConfirmationService.Confirmation confirmation;
            try {
                confirmation = confirmationService.request(principal, tool, arguments);
            } catch (IllegalStateException e) {
                audit(principal, name, false, McpAuditEvent.Outcome.DENIED, "confirmation store full");
                return toolError("Too many pending confirmations; retry later");
            }
            if (!audit(principal, name, false, McpAuditEvent.Outcome.PENDING_CONFIRMATION,
                    "confirmationId=" + confirmation.getId())) {
                // Never leave an unaudited pending write behind.
                try { confirmationService.reject(confirmation.getId()); }
                catch (RuntimeException e) { LOG.error("spring-mcp-guard: failed to withdraw unaudited confirmation", e); }
                return toolError("Audit unavailable; write operation was not queued");
            }
            ObjectNode r = textResult("Write operation requires human confirmation. confirmationId=" + confirmation.getId());
            r.put("confirmationId", confirmation.getId());
            r.put("status", confirmation.getStatus());
            return r;
        }
        return execute(tool, converted, principal, principal, McpAuditEvent.Outcome.ALLOWED);
    }

    /**
     * Execute a previously confirmed write call. Order matters:
     * peek -&gt; authorise -&gt; intent audit (if it fails, do not execute and keep
     * the pending call for retry) -&gt; atomically remove via approve -&gt; execute
     * -&gt; outcome audit (best-effort; its failure never re-runs or undoes the write).
     */
    public ObjectNode executeConfirmed(String confirmationId, McpPrincipal approver) {
        McpConfirmationService.PendingCall pending = peekQuietly(confirmationId);
        if (pending == null) {
            audit(approver, "(confirmation)", false, McpAuditEvent.Outcome.DENIED, "unknown confirmationId");
            return toolError("Unknown or already handled confirmation");
        }
        McpToolDefinition tool = pending.getTool();
        String requesterId = pending.getPrincipal() == null ? null : pending.getPrincipal().getId();
        if (!canConfirm(approver, tool, pending.getArguments())) {
            audit(approver, tool.getName(), false, McpAuditEvent.Outcome.DENIED,
                    "approver lacks mcp:confirm or tool permission, requester=" + requesterId);
            return toolError("Approver is not permitted to confirm this call");
        }
        if (approver.getId().equals(requesterId)) {
            audit(approver, tool.getName(), false, McpAuditEvent.Outcome.DENIED,
                    "self-approval forbidden, requester=" + requesterId);
            return toolError("Approver must differ from requester");
        }
        if (isDisabled(tool.getName())) {
            audit(approver, tool.getName(), false, McpAuditEvent.Outcome.DENIED,
                    "tool disabled, requester=" + requesterId);
            return toolError("Tool is disabled");
        }
        McpPrincipal requester = currentRequester(pending);
        if (requester == null || !permissionChecker.isAllowed(requester, tool, pending.getArguments())) {
            audit(approver, tool.getName(), false, McpAuditEvent.Outcome.DENIED,
                    "requester permission re-check failed, requester=" + requesterId);
            return toolError("Permission re-check failed");
        }
        Object[] converted;
        try {
            converted = invoker.validate(tool, pending.getArguments());
        } catch (IllegalArgumentException e) {
            audit(approver, tool.getName(), false, McpAuditEvent.Outcome.DENIED,
                    "validation failed: " + e.getMessage() + ", requester=" + requesterId);
            return toolError(e.getMessage());
        }
        if (!audit(approver, tool.getName(), false, McpAuditEvent.Outcome.APPROVED,
                "approved confirmationId=" + confirmationId + " requester=" + requesterId)) {
            return toolError("Audit unavailable; confirmation kept pending for retry");
        }
        McpConfirmationService.PendingCall approved;
        try {
            approved = confirmationService.approve(confirmationId);
        } catch (RuntimeException e) {
            LOG.error("spring-mcp-guard: confirmation approve failed for id=" + confirmationId, e);
            return toolError("Confirmation could not be completed; retry later");
        }
        if (approved == null) return toolError("Unknown or already handled confirmation");
        // Execution context is the requester's identity, not the approver's.
        return execute(tool, converted, approver, requester, McpAuditEvent.Outcome.CONFIRMED_EXECUTED);
    }

    /** Current requester principal via the directory if available, else the stored snapshot. Null = lookup failed. */
    private McpPrincipal currentRequester(McpConfirmationService.PendingCall pending) {
        McpPrincipal snapshot = pending.getPrincipal();
        if (snapshot == null || snapshot.getId() == null) return snapshot;
        try {
            Optional<McpPrincipal> current = principalDirectory.findById(snapshot.getId());
            if (current != null && current.isPresent()) {
                McpPrincipal found = current.get();
                return snapshot.getId().equals(found.getId()) ? found : null;
            }
            return snapshot;
        } catch (RuntimeException e) {
            LOG.error("spring-mcp-guard: principal directory lookup failed for requester=" + snapshot.getId(), e);
            return null; // fail closed
        }
    }

    private boolean canConfirm(McpPrincipal approver, McpToolDefinition tool, JsonNode arguments) {
        return approver != null && approver.isAuthenticated()
                && approver.hasPermission(CONFIRM_PERMISSION)
                && permissionChecker.isAllowed(approver, tool, arguments);
    }
    private void requireConfirmPermission(McpPrincipal approver) {
        if (approver == null || !approver.isAuthenticated() || !approver.hasPermission(CONFIRM_PERMISSION)) {
            throw new SecurityException("mcp:confirm permission required");
        }
    }

    /**
     * Pending-call detail for the human approver (tool, requester, arguments).
     * Returns null when unknown/expired; throws SecurityException when the
     * approver lacks {@code mcp:confirm} or the tool's permission.
     */
    public ObjectNode confirmationDetail(String confirmationId, McpPrincipal approver) {
        requireConfirmPermission(approver);
        McpConfirmationService.PendingCall pending = peekQuietly(confirmationId);
        if (pending == null) return null;
        if (!permissionChecker.isAllowed(approver, pending.getTool(), pending.getArguments())) {
            throw new SecurityException("approver lacks permission for tool " + pending.getTool().getName());
        }
        return pendingNode(confirmationId, pending);
    }
    /** @deprecated fail-closed stub kept for source compatibility; use {@link #confirmationDetail(String, McpPrincipal)}. */
    @Deprecated
    public ObjectNode confirmationDetail(String confirmationId) {
        return confirmationDetail(confirmationId, null);
    }

    /** Approver todo list: pending calls whose tool the approver may confirm. */
    public ObjectNode listConfirmations(McpPrincipal approver) {
        requireConfirmPermission(approver);
        ObjectNode r = mapper.createObjectNode();
        ArrayNode arr = r.putArray("confirmations");
        List<McpConfirmationService.PendingCall> pending;
        try {
            pending = confirmationService.listPending();
        } catch (RuntimeException e) {
            LOG.error("spring-mcp-guard: listing pending confirmations failed", e);
            pending = Collections.emptyList();
        }
        if (pending != null) {
            for (McpConfirmationService.PendingCall call : pending) {
                if (call == null || call.getConfirmationId() == null || call.getTool() == null) continue;
                if (!permissionChecker.isAllowed(approver, call.getTool(), call.getArguments())) continue;
                arr.add(pendingNode(call.getConfirmationId(), call));
            }
        }
        r.put("count", arr.size());
        return r;
    }

    private ObjectNode pendingNode(String confirmationId, McpConfirmationService.PendingCall pending) {
        ObjectNode r = mapper.createObjectNode();
        r.put("confirmationId", confirmationId);
        r.put("tool", pending.getTool().getName());
        r.put("requester", pending.getPrincipal() == null ? null : pending.getPrincipal().getId());
        JsonNode arguments = pending.getArguments();
        r.set("arguments", arguments == null ? mapper.createObjectNode() : arguments);
        if (pending.getCreatedAtMillis() > 0) {
            r.put("createdAt", Instant.ofEpochMilli(pending.getCreatedAtMillis()).toString());
        }
        if (pending.getExpiresAtMillis() > 0) {
            long remaining = Math.max(0L, (pending.getExpiresAtMillis() - clock.millis()) / 1000L);
            r.put("remainingSeconds", remaining);
            r.put("expiresAt", Instant.ofEpochMilli(pending.getExpiresAtMillis()).toString());
        }
        return r;
    }

    /**
     * Reject a pending call. Returns false when unknown/expired; throws
     * SecurityException when the approver lacks {@code mcp:confirm} or the tool permission.
     */
    public boolean reject(String confirmationId, McpPrincipal approver) {
        requireConfirmPermission(approver);
        McpConfirmationService.PendingCall pending = peekQuietly(confirmationId);
        if (pending == null) return false;
        if (!permissionChecker.isAllowed(approver, pending.getTool(), pending.getArguments())) {
            throw new SecurityException("approver lacks permission for tool " + pending.getTool().getName());
        }
        boolean removed;
        try {
            removed = confirmationService.reject(confirmationId);
        } catch (RuntimeException e) {
            LOG.error("spring-mcp-guard: confirmation reject failed for id=" + confirmationId, e);
            return false;
        }
        if (removed) {
            String requesterId = pending.getPrincipal() == null ? null : pending.getPrincipal().getId();
            audit(approver, pending.getTool().getName(), false, McpAuditEvent.Outcome.REJECTED,
                    "rejected confirmationId=" + confirmationId + " requester=" + requesterId);
        }
        return removed;
    }

    /** Recent audit events (oldest first) from the default logger's ring buffer. */
    public ObjectNode auditRecent(int limit, McpPrincipal approver) {
        requireConfirmPermission(approver);
        int capped = Math.max(0, Math.min(limit, 200));
        ObjectNode r = mapper.createObjectNode();
        ArrayNode arr = r.putArray("events");
        if (auditLogger instanceof LoggingMcpAuditLogger) {
            for (McpAuditEvent event : ((LoggingMcpAuditLogger) auditLogger).recent(capped)) {
                ObjectNode e = arr.addObject();
                e.put("timestamp", Instant.ofEpochMilli(event.getTimestampMillis()).toString());
                e.put("principal", event.getPrincipalId());
                e.put("tool", event.getToolName());
                e.put("readOnly", event.isReadOnly());
                e.put("outcome", event.getOutcome() == null ? null : event.getOutcome().name());
                e.put("detail", event.getDetail());
            }
        }
        r.put("count", arr.size());
        return r;
    }

    private McpConfirmationService.PendingCall peekQuietly(String confirmationId) {
        if (confirmationId == null) return null;
        try {
            return confirmationService.peek(confirmationId);
        } catch (RuntimeException e) {
            LOG.error("spring-mcp-guard: confirmation peek failed for id=" + confirmationId, e);
            return null;
        }
    }

    private ObjectNode execute(McpToolDefinition tool, Object[] converted, McpPrincipal auditPrincipal,
                               McpPrincipal contextPrincipal, McpAuditEvent.Outcome outcome) {
        Object value;
        try {
            executionContext.before(contextPrincipal, tool);
            try {
                value = invoker.invokeValidated(tool, converted);
            } finally {
                safeAfter();
            }
        } catch (Exception e) {
            // Full stack server-side; audit/callers only see the exception type,
            // never the raw message (it may contain business data).
            LOG.error("spring-mcp-guard: tool '" + tool.getName() + "' execution failed", e);
            audit(auditPrincipal, tool.getName(), tool.isReadOnly(), McpAuditEvent.Outcome.ERROR,
                    "exceptionType=" + e.getClass().getName());
            return toolError("Tool execution failed");
        }
        String text;
        try {
            text = value == null ? "null" : (value instanceof String ? (String) value : mapper.writeValueAsString(value));
        } catch (Exception e) {
            LOG.error("spring-mcp-guard: serialising result of tool '" + tool.getName() + "' failed", e);
            audit(auditPrincipal, tool.getName(), tool.isReadOnly(), McpAuditEvent.Outcome.ERROR,
                    "exceptionType=" + e.getClass().getName());
            return toolError("Tool execution failed");
        }
        boolean truncated = false;
        if (maxResultBytes > 0 && text.getBytes(UTF_8).length > maxResultBytes) {
            text = truncate(text, maxResultBytes);
            truncated = true;
        }
        audit(auditPrincipal, tool.getName(), tool.isReadOnly(), outcome, truncated ? "ok truncated=true" : "ok");
        return textResult(text);
    }
    private void safeAfter() {
        try {
            executionContext.after();
        } catch (RuntimeException e) {
            LOG.error("spring-mcp-guard: execution context after() failed", e);
        }
    }
    private String truncate(String text, int maxBytes) {
        String marker = "\n[truncated: result exceeded " + maxBytes + " bytes]";
        int budget = Math.max(0, maxBytes - marker.getBytes(UTF_8).length);
        byte[] bytes = text.getBytes(UTF_8);
        return new String(bytes, 0, Math.min(budget, bytes.length), UTF_8) + marker;
    }

    private String argumentsSizeProblem(JsonNode arguments) {
        if (maxArgumentsDepth > 0 && depth(arguments, 1) > maxArgumentsDepth) {
            return "arguments nested deeper than " + maxArgumentsDepth + " levels";
        }
        if (maxArgumentsBytes > 0) {
            try {
                if (mapper.writeValueAsBytes(arguments).length > maxArgumentsBytes) {
                    return "arguments larger than " + maxArgumentsBytes + " bytes";
                }
            } catch (Exception e) {
                LOG.error("spring-mcp-guard: measuring arguments size failed", e);
                return "arguments could not be measured";
            }
        }
        return null;
    }
    private int depth(JsonNode node, int current) {
        if (node == null || !node.isContainerNode()) return current;
        if (current > maxArgumentsDepth) return current;
        int max = current;
        Iterator<JsonNode> children = node.elements();
        while (children.hasNext()) max = Math.max(max, depth(children.next(), current + 1));
        return max;
    }

    /** Fixed one-minute window per principal+tool. The counter map is capped to bound memory. */
    private boolean tryAcquireRate(McpPrincipal principal, String toolName) {
        if (rateLimitPerMinute <= 0) return true;
        String key = (principal == null || principal.getId() == null ? "(anonymous)" : principal.getId())
                + "\n" + toolName;
        long window = clock.millis() / 60000L;
        synchronized (rateWindows) {
            long[] entry = rateWindows.get(key);
            if (entry == null) {
                if (rateWindows.size() >= rateLimitMaxEntries) {
                    Iterator<Map.Entry<String, long[]>> it = rateWindows.entrySet().iterator();
                    while (it.hasNext()) {
                        if (it.next().getValue()[0] != window) it.remove();
                    }
                    if (rateWindows.size() >= rateLimitMaxEntries) return false; // fail closed, bounded memory
                }
                entry = new long[]{window, 0L};
                rateWindows.put(key, entry);
            }
            if (entry[0] != window) { entry[0] = window; entry[1] = 0L; }
            entry[1]++;
            return entry[1] <= rateLimitPerMinute;
        }
    }

    /** Audit must never break business flow. Returns false when the record was not written. */
    private boolean audit(McpPrincipal p, String tool, boolean readOnly, McpAuditEvent.Outcome outcome, String detail) {
        try {
            auditLogger.log(new McpAuditEvent(p == null ? null : p.getId(), tool, readOnly, outcome, detail));
            return true;
        } catch (Throwable t) {
            LOG.error("spring-mcp-guard: audit logging failed (outcome=" + outcome + ", tool=" + tool + ")", t);
            return false;
        }
    }

    private ObjectNode textResult(String text) {
        ObjectNode r = mapper.createObjectNode();
        r.putArray("content").addObject().put("type", "text").put("text", text);
        r.put("isError", false);
        return r;
    }
    private ObjectNode toolError(String text) {
        ObjectNode r = textResult(text);
        r.put("isError", true);
        return r;
    }
    private ObjectNode result(JsonNode id, ObjectNode result) {
        ObjectNode r = mapper.createObjectNode();
        r.put("jsonrpc", "2.0"); r.set("id", id); r.set("result", result);
        return r;
    }
    private ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode r = mapper.createObjectNode();
        r.put("jsonrpc", "2.0");
        if (id == null) r.putNull("id"); else r.set("id", id);
        ObjectNode e = r.putObject("error"); e.put("code", code); e.put("message", message);
        return r;
    }
    private String sanitize(String name) {
        if (name == null) return "(null)";
        String clean = name.replaceAll("[^A-Za-z0-9_.-]", "?");
        return clean.length() > 64 ? clean.substring(0, 64) : clean;
    }
}
