package io.github.sssjack.mcpguard.demo;

import io.github.sssjack.mcpguard.annotation.McpExposed;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;

/** Existing business controller. Only annotated methods become MCP tools. */
@RestController
public class OrderController {
    private final List<Map<String, Object>> orders = new ArrayList<Map<String, Object>>();

    public OrderController() {
        orders.add(order(1001L, "sales", 1299.0, "PAID"));
        orders.add(order(1002L, "sales", 499.0, "PAID"));
        orders.add(order(2001L, "support", 199.0, "PAID"));
    }
    private Map<String, Object> order(long id, String dept, double amount, String status) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", id); m.put("department", dept); m.put("amount", amount); m.put("status", status);
        return m;
    }

    @GetMapping("/api/orders")
    @McpExposed(description = "Query orders of one department (read-only)", readOnly = true, permission = "order:read")
    public List<Map<String, Object>> queryOrders(String department) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> o : orders) {
            if (department == null || department.equals(o.get("department"))) out.add(o);
        }
        return out;
    }

    @McpExposed(description = "Refund one order (write, needs human confirmation)", readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) {
        for (Map<String, Object> o : orders) {
            if (Long.valueOf(orderId).equals(o.get("id"))) { o.put("status", "REFUNDED"); return "Order " + orderId + " refunded"; }
        }
        return "Order " + orderId + " not found";
    }

    /** Not annotated: invisible to MCP clients, still a normal HTTP endpoint if mapped. */
    public String internalAdminStats() { return "internal only"; }
}
