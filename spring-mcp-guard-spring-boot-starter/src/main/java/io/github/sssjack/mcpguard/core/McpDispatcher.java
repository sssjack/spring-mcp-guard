package io.github.sssjack.mcpguard.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.sssjack.mcpguard.spi.McpAuditLogger;
import io.github.sssjack.mcpguard.spi.McpConfirmationService;
import io.github.sssjack.mcpguard.spi.McpPermissionChecker;

import java.lang.reflect.Parameter;

/**
 * Minimal MCP protocol layer (JSON-RPC 2.0): initialize / ping / tools/list / tools/call.
 *
 * Why not the official MCP Java SDK? As verified 2026-12-25, io.modelcontextprotocol.sdk:mcp
 * (2.2.1) requires Java 17+, which excludes the Spring Boot 2.7 / Java 8 legacy systems
 * this project targets. This dispatcher therefore implements the protocol subset directly
 * with no SDK dependency; swapping in the SDK for Boot 3 / Java 17 is on the roadmap.
 */
public class McpDispatcher {
    public static final String PROTOCOL_VERSION = "2025-11-25";
    private final McpToolScanner scanner;
    private final McpToolInvoker invoker;
    private final McpPermissionChecker permissionChecker;
    private final McpConfirmationService confirmationService;
    private final McpAuditLogger auditLogger;
    private final ObjectMapper mapper;

    public McpDispatcher(McpToolScanner scanner, McpToolInvoker invoker, McpPermissionChecker permissionChecker,
                         McpConfirmationService confirmationService, McpAuditLogger auditLogger, ObjectMapper mapper) {
        this.scanner = scanner; this.invoker = invoker; this.permissionChecker = permissionChecker;
        this.confirmationService = confirmationService; this.auditLogger = auditLogger; this.mapper = mapper;
    }

    /** Returns the JSON-RPC response, or null for notifications. */
    public ObjectNode handle(JsonNode request, McpPrincipal principal) {
        String method = request.path("method").asText("");
        JsonNode id = request.get("id");
        if (id == null) return null; // notification
        try {
            if ("initialize".equals(method)) return result(id, initializeResult());
            if ("ping".equals(method)) return result(id, mapper.createObjectNode());
            if ("tools/list".equals(method)) return result(id, toolsList(principal));
            if ("tools/call".equals(method)) return result(id, toolsCall(request.path("params"), principal));
            return error(id, -32601, "Method not found: " + method);
        } catch (Exception e) {
            return error(id, -32603, "Internal error");
        }
    }

    private ObjectNode initializeResult() {
        ObjectNode r = mapper.createObjectNode();
        r.put("protocolVersion", PROTOCOL_VERSION);
        r.putObject("capabilities").putObject("tools");
        ObjectNode info = r.putObject("serverInfo");
        info.put("name", "spring-mcp-guard");
        info.put("version", "0.1.0");
        return r;
    }

    /** Only tools the caller is permitted to use are listed. */
    private ObjectNode toolsList(McpPrincipal principal) {
        ObjectNode r = mapper.createObjectNode();
        ArrayNode arr = r.putArray("tools");
        for (McpToolDefinition tool : scanner.getTools()) {
            if (!permissionChecker.isAllowed(principal, tool, null)) continue;
            ObjectNode t = arr.addObject();
            t.put("name", tool.getName());
            t.put("description", tool.getDescription());
            ObjectNode schema = t.putObject("inputSchema");
            schema.put("type", "object");
            ObjectNode props = schema.putObject("properties");
            ArrayNode required = schema.putArray("required");
            for (Parameter p : tool.getMethod().getParameters()) {
                props.putObject(p.getName()).put("type", jsonType(p.getType()));
                required.add(p.getName());
            }
            schema.put("additionalProperties", false);
            ObjectNode ann = t.putObject("annotations");
            ann.put("readOnlyHint", tool.isReadOnly());
        }
        return r;
    }

    private ObjectNode toolsCall(JsonNode params, McpPrincipal principal) {
        String name = params.path("name").asText("");
        JsonNode arguments = params.get("arguments");
        McpToolDefinition tool = scanner.getTool(name);
        if (tool == null || !permissionChecker.isAllowed(principal, tool, arguments)) {
            // Same generic error either way: no tool-name enumeration oracle.
            audit(principal, sanitize(name), tool != null && tool.isReadOnly(), McpAuditEvent.Outcome.DENIED, "denied");
            return toolError("Tool not available");
        }
        if (!tool.isReadOnly()) {
            McpConfirmationService.Confirmation c = confirmationService.request(principal, tool, arguments);
            audit(principal, name, false, McpAuditEvent.Outcome.PENDING_CONFIRMATION, "confirmationId=" + c.getId());
            ObjectNode r = textResult("Write operation requires human confirmation. confirmationId=" + c.getId());
            r.put("confirmationId", c.getId());
            r.put("status", c.getStatus());
            return r;
        }
        return execute(tool, arguments, principal, McpAuditEvent.Outcome.ALLOWED);
    }

    /** Execute a previously confirmed write call. Called by the confirmation endpoint. */
    public ObjectNode executeConfirmed(String confirmationId, McpPrincipal approver) {
        McpConfirmationService.PendingCall pending = confirmationService.peek(confirmationId);
        if (pending == null) {
            audit(approver, "(confirmation)", false, McpAuditEvent.Outcome.DENIED, "unknown confirmationId");
            return toolError("Unknown or already handled confirmation");
        }
        String requesterId = pending.getPrincipal() == null ? null : pending.getPrincipal().getId();
        if (approver == null || !approver.isAuthenticated() || approver.getId().equals(requesterId)) {
            audit(approver, pending.getTool().getName(), false, McpAuditEvent.Outcome.DENIED, "self-approval forbidden, requester=" + requesterId);
            return toolError("Approver must differ from requester");
        }
        if (!permissionChecker.isAllowed(approver, pending.getTool(), pending.getArguments())
                || !permissionChecker.isAllowed(pending.getPrincipal(), pending.getTool(), pending.getArguments())) {
            audit(approver, pending.getTool().getName(), false, McpAuditEvent.Outcome.DENIED, "permission re-check failed, requester=" + requesterId);
            return toolError("Permission re-check failed");
        }
        if (confirmationService.approve(confirmationId) == null) return toolError("Unknown or already handled confirmation");
        audit(approver, pending.getTool().getName(), false, McpAuditEvent.Outcome.PENDING_CONFIRMATION,
                "approved confirmationId=" + confirmationId + " requester=" + requesterId);
        return execute(pending.getTool(), pending.getArguments(), approver, McpAuditEvent.Outcome.CONFIRMED_EXECUTED);
    }

    /** Pending-call detail for the human approver (tool, requester, arguments). */
    public ObjectNode confirmationDetail(String confirmationId) {
        McpConfirmationService.PendingCall pending = confirmationService.peek(confirmationId);
        if (pending == null) return null;
        ObjectNode r = mapper.createObjectNode();
        r.put("confirmationId", confirmationId);
        r.put("tool", pending.getTool().getName());
        r.put("requester", pending.getPrincipal() == null ? null : pending.getPrincipal().getId());
        r.set("arguments", pending.getArguments());
        return r;
    }

    public boolean reject(String confirmationId, McpPrincipal approver) {
        boolean ok = confirmationService.reject(confirmationId);
        if (ok) audit(approver, "(confirmation)", false, McpAuditEvent.Outcome.REJECTED, "confirmationId=" + confirmationId);
        return ok;
    }

    private ObjectNode execute(McpToolDefinition tool, JsonNode arguments, McpPrincipal principal, McpAuditEvent.Outcome outcome) {
        try {
            Object value = invoker.invoke(tool, arguments);
            audit(principal, tool.getName(), tool.isReadOnly(), outcome, "ok");
            String text = value == null ? "null" : (value instanceof String ? (String) value : mapper.writeValueAsString(value));
            return textResult(text);
        } catch (Exception e) {
            audit(principal, tool.getName(), tool.isReadOnly(), McpAuditEvent.Outcome.ERROR, String.valueOf(e.getMessage()));
            return toolError("Tool execution failed");
        }
    }

    private void audit(McpPrincipal p, String tool, boolean readOnly, McpAuditEvent.Outcome outcome, String detail) {
        auditLogger.log(new McpAuditEvent(p == null ? null : p.getId(), tool, readOnly, outcome, detail));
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
        r.put("jsonrpc", "2.0"); r.set("id", id);
        ObjectNode e = r.putObject("error"); e.put("code", code); e.put("message", message);
        return r;
    }
    private String jsonType(Class<?> type) {
        if (type == int.class || type == long.class || type == Integer.class || type == Long.class) return "integer";
        if (Number.class.isAssignableFrom(type) || type.isPrimitive() && type != boolean.class && type != char.class) return "number";
        if (type == boolean.class || type == Boolean.class) return "boolean";
        return "string";
    }
    private String sanitize(String name) {
        if (name == null) return "(null)";
        String clean = name.replaceAll("[^A-Za-z0-9_.-]", "?");
        return clean.length() > 64 ? clean.substring(0, 64) : clean;
    }
}
