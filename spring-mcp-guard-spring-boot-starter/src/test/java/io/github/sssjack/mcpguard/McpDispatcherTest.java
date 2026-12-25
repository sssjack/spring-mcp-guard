package io.github.sssjack.mcpguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.sssjack.mcpguard.annotation.McpExposed;
import io.github.sssjack.mcpguard.core.*;
import io.github.sssjack.mcpguard.spi.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class McpDispatcherTest {
    @RestController
    static class OrderController {
        boolean refunded;
        @McpExposed(description = "Query orders", readOnly = true, permission = "order:read")
        public String queryOrders(String department) { return "orders-of-" + department; }

        @McpExposed(description = "Refund an order", readOnly = false, permission = "order:refund")
        public String refundOrder(long orderId) { refunded = true; return "refunded-" + orderId; }

        public String secretAdmin() { return "should-never-be-exposed"; }
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final OrderController controller = new OrderController();
    private final List<McpAuditEvent> audits = new ArrayList<McpAuditEvent>();
    private final McpDispatcher dispatcher = new McpDispatcher(
            new McpToolScanner(Collections.singletonList(controller)),
            new McpToolInvoker(mapper),
            new DefaultMcpPermissionChecker(),
            new InMemoryMcpConfirmationService(),
            new McpAuditLogger() { public void log(McpAuditEvent e) { audits.add(e); } },
            mapper);

    private McpPrincipal user(String... perms) {
        return new McpPrincipal("alice", new HashSet<String>(Arrays.asList(perms)));
    }
    private ObjectNode call(String json, McpPrincipal p) throws Exception {
        return dispatcher.handle(mapper.readTree(json), p);
    }

    @Test void unannotatedMethodsAreNeverExposed() throws Exception {
        ObjectNode r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", user("order:read", "order:refund"));
        String tools = r.path("result").path("tools").toString();
        assertTrue(tools.contains("queryOrders"));
        assertFalse(tools.contains("secretAdmin"));
    }

    @Test void toolsListHidesToolsWithoutPermission() throws Exception {
        ObjectNode r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", user("order:read"));
        String tools = r.path("result").path("tools").toString();
        assertTrue(tools.contains("queryOrders"));
        assertFalse(tools.contains("refundOrder"));
    }

    @Test void anonymousIsDenied() throws Exception {
        ObjectNode r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"queryOrders\",\"arguments\":{\"department\":\"sales\"}}}",
                McpPrincipal.anonymous());
        assertTrue(r.path("result").path("isError").asBoolean());
    }

    @Test void readOnlyToolExecutesImmediately() throws Exception {
        ObjectNode r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"queryOrders\",\"arguments\":{\"department\":\"sales\"}}}",
                user("order:read"));
        assertFalse(r.path("result").path("isError").asBoolean());
        assertTrue(r.toString().contains("orders-of-sales"));
    }

    @Test void writeToolWaitsForHumanConfirmation() throws Exception {
        ObjectNode r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"refundOrder\",\"arguments\":{\"orderId\":42}}}",
                user("order:refund"));
        assertFalse(controller.refunded, "write must not execute before confirmation");
        String confirmationId = r.path("result").path("confirmationId").asText();
        assertFalse(confirmationId.isEmpty());

        ObjectNode done = dispatcher.executeConfirmed(confirmationId, new McpPrincipal("boss", new HashSet<String>(Arrays.asList("mcp:confirm", "order:refund"))));
        assertTrue(controller.refunded);
        assertTrue(done.toString().contains("refunded-42"));
        assertFalse(audits.isEmpty());
    }

    @Test void selfApprovalIsForbidden() throws Exception {
        ObjectNode r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"refundOrder\",\"arguments\":{\"orderId\":42}}}",
                user("order:refund", "mcp:confirm"));
        String confirmationId = r.path("result").path("confirmationId").asText();
        ObjectNode done = dispatcher.executeConfirmed(confirmationId, user("mcp:confirm", "order:refund"));
        assertTrue(done.path("isError").asBoolean());
        assertFalse(controller.refunded);
    }

    @Test void initializeHandshake() throws Exception {
        ObjectNode r = call("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{}}", user());
        assertEquals("spring-mcp-guard", r.path("result").path("serverInfo").path("name").asText());
    }
}
