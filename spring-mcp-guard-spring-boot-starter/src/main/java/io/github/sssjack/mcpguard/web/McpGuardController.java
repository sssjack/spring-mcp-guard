package io.github.sssjack.mcpguard.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.sssjack.mcpguard.core.McpDispatcher;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;

/** MCP JSON-RPC endpoint (POST /mcp) plus human-confirmation endpoints. */
@RestController
public class McpGuardController {
    private final McpDispatcher dispatcher;
    private final McpPrincipalResolver principalResolver;

    public McpGuardController(McpDispatcher dispatcher, McpPrincipalResolver principalResolver) {
        this.dispatcher = dispatcher; this.principalResolver = principalResolver;
    }

    @PostMapping(value = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> mcp(@RequestBody JsonNode request, HttpServletRequest http) {
        if (!originOk(http)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        ObjectNode response = dispatcher.handle(request, principalResolver.resolve(http));
        return response == null ? ResponseEntity.accepted().build() : ResponseEntity.ok(response);
    }

    @GetMapping(value = "/mcp/confirmations/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> detail(@PathVariable String id, HttpServletRequest http) {
        McpPrincipal approver = principalResolver.resolve(http);
        if (!approver.isAuthenticated() || !approver.hasPermission("mcp:confirm")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        ObjectNode detail = dispatcher.confirmationDetail(id);
        return detail == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(detail);
    }

    @PostMapping(value = "/mcp/confirmations/{id}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> approve(@PathVariable String id, HttpServletRequest http) {
        if (!originOk(http)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        McpPrincipal approver = principalResolver.resolve(http);
        if (!approver.isAuthenticated() || !approver.hasPermission("mcp:confirm")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return ResponseEntity.ok(dispatcher.executeConfirmed(id, approver));
    }

    @PostMapping(value = "/mcp/confirmations/{id}/reject")
    public ResponseEntity<Void> reject(@PathVariable String id, HttpServletRequest http) {
        McpPrincipal approver = principalResolver.resolve(http);
        if (!approver.isAuthenticated() || !approver.hasPermission("mcp:confirm")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return dispatcher.reject(id, approver) ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
    }
    /** Reject cross-origin browser posts (CSRF / DNS-rebinding guard). Non-browser clients send no Origin. */
    private boolean originOk(HttpServletRequest http) {
        String origin = http.getHeader("Origin");
        if (origin == null) return true;
        String host = http.getHeader("Host");
        return host != null && (origin.equals("http://" + host) || origin.equals("https://" + host));
    }
}
