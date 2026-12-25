package io.github.sssjack.mcpguard.demo;

import io.github.sssjack.mcpguard.annotation.McpExposed;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Existing business controller. Only annotated methods become MCP tools. */
@RestController
public class OrderController {
    private final List<Map<String, Object>> orders = new CopyOnWriteArrayList<Map<String, Object>>();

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
            // Snapshot each order under its lock so callers/serialisation never
            // see a half-updated map or mutate the stored one.
            synchronized (o) {
                if (department == null || department.equals(o.get("department"))) {
                    out.add(new LinkedHashMap<String, Object>(o));
                }
            }
        }
        return out;
    }

    @McpExposed(description = "Refund one order (write, needs human confirmation)", readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) {
        for (Map<String, Object> o : orders) {
            synchronized (o) {
                if (Long.valueOf(orderId).equals(o.get("id"))) {
                    if ("REFUNDED".equals(o.get("status"))) {
                        return "Order " + orderId + " already refunded（已退款）";
                    }
                    o.put("status", "REFUNDED");
                    return "Order " + orderId + " refunded";
                }
            }
        }
        return "Order " + orderId + " not found";
    }

    /** Not annotated: invisible to MCP clients, still a normal HTTP endpoint if mapped. */
    public String internalAdminStats() { return "internal only"; }
}
