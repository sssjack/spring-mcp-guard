package io.github.sssjack.mcpguard.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.sssjack.mcpguard.core.McpDispatcher;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;

/**
 * MCP JSON-RPC endpoint (POST /mcp) plus human-confirmation endpoints.
 * Authorisation itself lives in {@link McpDispatcher}; this controller maps
 * outcomes to HTTP status codes and JSON {@code {error, hint}} bodies.
 */
@RestController
public class McpGuardController {
    private static final Log LOG = LogFactory.getLog(McpGuardController.class);
    private final McpDispatcher dispatcher;
    private final McpPrincipalResolver principalResolver;
    private final ObjectMapper mapper = new ObjectMapper();

    public McpGuardController(McpDispatcher dispatcher, McpPrincipalResolver principalResolver) {
        this.dispatcher = dispatcher; this.principalResolver = principalResolver;
    }

    @PostMapping(value = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> mcp(@RequestBody(required = false) JsonNode request, HttpServletRequest http) {
        if (!originOk(http)) return forbidden("cross-origin request rejected");
        ObjectNode response = dispatcher.handle(request, resolve(http));
        return response == null ? ResponseEntity.accepted().build() : ResponseEntity.ok(response);
    }

    /** Approver todo list. */
    @GetMapping(value = "/mcp/confirmations", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> list(HttpServletRequest http) {
        try {
            return ResponseEntity.ok(dispatcher.listConfirmations(resolve(http)));
        } catch (SecurityException e) {
            return forbidden("mcp:confirm permission required");
        }
    }

    @GetMapping(value = "/mcp/confirmations/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> detail(@PathVariable String id, HttpServletRequest http) {
        try {
            ObjectNode detail = dispatcher.confirmationDetail(id, resolve(http));
            return detail == null ? notFound("unknown or expired confirmation") : ResponseEntity.ok(detail);
        } catch (SecurityException e) {
            return forbidden("approver lacks mcp:confirm or the tool permission");
        }
    }

    @PostMapping(value = "/mcp/confirmations/{id}/approve",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> approve(@PathVariable String id, HttpServletRequest http) {
        if (!originOk(http)) return forbidden("cross-origin request rejected");
        McpPrincipal approver = resolve(http);
        try {
            ObjectNode detail = dispatcher.confirmationDetail(id, approver);
            if (detail == null) return notFound("unknown or expired confirmation");
            if (approver.getId() != null && approver.getId().equals(detail.path("requester").asText(null))) {
                return forbidden("approver must differ from requester");
            }
        } catch (SecurityException e) {
            return forbidden("approver lacks mcp:confirm or the tool permission");
        }
        return ResponseEntity.ok(dispatcher.executeConfirmed(id, approver));
    }

    @PostMapping(value = "/mcp/confirmations/{id}/reject",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> reject(@PathVariable String id, HttpServletRequest http) {
        if (!originOk(http)) return forbidden("cross-origin request rejected");
        try {
            if (!dispatcher.reject(id, resolve(http))) return notFound("unknown or expired confirmation");
            ObjectNode r = mapper.createObjectNode();
            r.put("confirmationId", id);
            r.put("status", "rejected");
            return ResponseEntity.ok(r);
        } catch (SecurityException e) {
            return forbidden("approver lacks mcp:confirm or the tool permission");
        }
    }

    /** Recent audit events (default in-memory buffer), limit capped at 200. */
    @GetMapping(value = "/mcp/audit", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> audit(@RequestParam(value = "limit", defaultValue = "50") int limit,
                                            HttpServletRequest http) {
        try {
            return ResponseEntity.ok(dispatcher.auditRecent(limit, resolve(http)));
        } catch (SecurityException e) {
            return forbidden("mcp:confirm permission required");
        }
    }

    /** A resolver returning null (or throwing) means anonymous, never an NPE. */
    private McpPrincipal resolve(HttpServletRequest http) {
        try {
            McpPrincipal principal = principalResolver == null ? null : principalResolver.resolve(http);
            return principal == null ? McpPrincipal.anonymous() : principal;
        } catch (RuntimeException e) {
            LOG.error("spring-mcp-guard: principal resolver failed; treating caller as anonymous", e);
            return McpPrincipal.anonymous();
        }
    }
    private ResponseEntity<ObjectNode> forbidden(String error) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBody(error,
                "authenticate with an identity holding the required permission"));
    }
    private ResponseEntity<ObjectNode> notFound(String error) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(errorBody(error,
                "the confirmation may have expired or already been handled"));
    }
    private ObjectNode errorBody(String error, String hint) {
        ObjectNode body = mapper.createObjectNode();
        body.put("error", error);
        body.put("hint", hint);
        return body;
    }
    /** Reject cross-origin browser posts (CSRF / DNS-rebinding guard). Non-browser clients send no Origin. */
    private boolean originOk(HttpServletRequest http) {
        String origin = http.getHeader("Origin");
        if (origin == null) return true;
        String host = http.getHeader("Host");
        return host != null && (origin.equals("http://" + host) || origin.equals("https://" + host));
    }
}
