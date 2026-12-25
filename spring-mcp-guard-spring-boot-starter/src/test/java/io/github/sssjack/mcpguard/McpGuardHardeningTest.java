package io.github.sssjack.mcpguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.sssjack.mcpguard.annotation.McpExposed;
import io.github.sssjack.mcpguard.annotation.McpParam;
import io.github.sssjack.mcpguard.core.McpAuditEvent;
import io.github.sssjack.mcpguard.core.McpDispatcher;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolDefinition;
import io.github.sssjack.mcpguard.core.McpToolInvoker;
import io.github.sssjack.mcpguard.core.McpToolScanner;
import io.github.sssjack.mcpguard.spi.DefaultMcpPermissionChecker;
import io.github.sssjack.mcpguard.spi.InMemoryMcpConfirmationService;
import io.github.sssjack.mcpguard.spi.LoggingMcpAuditLogger;
import io.github.sssjack.mcpguard.spi.McpAuditLogger;
import io.github.sssjack.mcpguard.spi.McpConfirmationService;
import io.github.sssjack.mcpguard.spi.McpExecutionContext;
import io.github.sssjack.mcpguard.spi.McpPrincipalDirectory;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;
import io.github.sssjack.mcpguard.web.MaxBodySizeFilter;
import io.github.sssjack.mcpguard.web.McpGuardController;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.FilterChain;
import javax.servlet.ServletInputStream;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class McpGuardHardeningTest {

    // ---------- fixtures ----------
    enum Color { RED, GREEN }
    static class Address { public String city; public int zip; }
    static class CreateOrder {
        public String sku;
        public long quantity;
        public Color color;
        public Address address;
        public List<Long> tagIds;
        private String note;
        public String getNote() { return note; }
        public void setNote(String note) { this.note = note; }
    }
    static class TreeNode { public String name; public TreeNode child; }

    @RestController
    static class Tools {
        final AtomicInteger refunds = new AtomicInteger();
        volatile String lastContextPrincipal;
        @McpExposed(description = "Query", readOnly = true, permission = "order:read")
        public String queryOrders(String department) { return "orders-of-" + department; }
        @McpExposed(description = "Refund", readOnly = false, permission = "order:refund")
        public String refundOrder(long orderId) { refunds.incrementAndGet(); return "refunded-" + orderId; }
        @McpExposed(readOnly = true, permission = "order:read")
        public long sumIds(List<Long> ids) { long s = 0; for (Long id : ids) s += id; return s; }
        @McpExposed(readOnly = true, permission = "order:read")
        public String createOrder(CreateOrder order) { return order.sku + "x" + order.quantity; }
        @McpExposed(readOnly = true, permission = "order:read")
        public String paint(Color color, java.sql.Date day, Map<String, Long> quotas, Optional<String> label,
                            @McpParam(description = "page size", required = false) Integer pageSize) {
            return color + "/" + day + "/" + quotas.size() + "/" + label.orElse("-") + "/" + pageSize;
        }
        @McpExposed(readOnly = true, permission = "order:read")
        public String walk(TreeNode root) { return root.name; }
        @McpExposed(readOnly = true, permission = "order:read")
        public String big() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 5000; i++) sb.append('x');
            return sb.toString();
        }
        @McpExposed(readOnly = true, permission = "order:read")
        public String fail() { throw new IllegalStateException("secret-db-password-hunter2"); }
        @McpExposed(readOnly = true, permission = "order:read")
        public String echoMap(Map<String, Object> payload) { return String.valueOf(payload.size()); }
        @McpExposed(readOnly = true, permission = "")
        public String noPermission() { return "never"; }
        @io.swagger.v3.oas.annotations.Operation(summary = "Swagger summary wins")
        @McpExposed(readOnly = true, permission = "order:read")
        public String swaggerTool() { return "s"; }
        @io.swagger.annotations.ApiOperation(value = "Legacy swagger value")
        @McpExposed(readOnly = true, permission = "order:read")
        public String legacySwaggerTool() { return "s"; }
        @McpExposed(readOnly = true, permission = "order:read")
        public String generatedDescriptionTool() { return "g"; }
    }
    @Service
    static class ServiceTools {
        @McpExposed(readOnly = true, permission = "svc:read")
        public String servicePing() { return "pong"; }
    }
    @Component
    static class ComponentTools {
        @McpExposed(readOnly = true, permission = "svc:read")
        public String componentPing() { return "pong"; }
    }

    static class MutableClock extends Clock {
        volatile long millis;
        MutableClock(long millis) { this.millis = millis; }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public long millis() { return millis; }
    }

    static class Harness {
        final ObjectMapper mapper = new ObjectMapper();
        final Tools tools = new Tools();
        final List<McpAuditEvent> audits = Collections.synchronizedList(new ArrayList<McpAuditEvent>());
        final InMemoryMcpConfirmationService confirmations;
        final McpDispatcher dispatcher;
        Harness() { this(new InMemoryMcpConfirmationService(), null); }
        Harness(InMemoryMcpConfirmationService confirmations, McpAuditLogger auditLogger) {
            this.confirmations = confirmations;
            McpAuditLogger logger = auditLogger != null ? auditLogger
                    : new McpAuditLogger() { public void log(McpAuditEvent e) { audits.add(e); } };
            this.dispatcher = new McpDispatcher(
                    new McpToolScanner(Collections.<Object>singletonList(tools)),
                    new McpToolInvoker(mapper), new DefaultMcpPermissionChecker(),
                    confirmations, logger, mapper);
        }
        ObjectNode call(String json, McpPrincipal p) throws Exception {
            return dispatcher.handle(mapper.readTree(json), p);
        }
        String requestRefund() throws Exception {
            ObjectNode r = call(callJson("refundOrder", "{\"orderId\":42}"), alice("order:refund"));
            return r.path("result").path("confirmationId").asText();
        }
        boolean hasOutcome(McpAuditEvent.Outcome outcome) {
            synchronized (audits) {
                for (McpAuditEvent e : audits) if (e.getOutcome() == outcome) return true;
            }
            return false;
        }
    }
    static String callJson(String tool, String arguments) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\""
                + tool + "\",\"arguments\":" + arguments + "}}";
    }
    static McpPrincipal alice(String... perms) {
        return new McpPrincipal("alice", new HashSet<String>(Arrays.asList(perms)));
    }
    static McpPrincipal boss(String... perms) {
        return new McpPrincipal("boss", new HashSet<String>(Arrays.asList(perms)));
    }
    static boolean isError(ObjectNode r) { return r.path("result").path("isError").asBoolean(); }
    static String text(ObjectNode r) {
        return r.path("result").path("content").path(0).path("text").asText("");
    }

    // ---------- principal / audit event ----------
    @Test void hasPermissionFailClosedOnNullAndEmpty() {
        McpPrincipal star = new McpPrincipal("x", new HashSet<String>(Arrays.asList("*")));
        assertFalse(star.hasPermission(null));
        assertFalse(star.hasPermission(""));
        assertFalse(star.hasPermission("  "));
        assertTrue(star.hasPermission("anything"));
        assertFalse(alice("a").hasPermission("b"));
    }

    @Test void auditEventSanitisesAndRendersStructured() {
        McpAuditEvent e = new McpAuditEvent("al\nice\r\nFORGED", "tool\"x", true,
                McpAuditEvent.Outcome.DENIED, "line1\nline2");
        String s = e.toString();
        assertFalse(s.contains("\n"));
        assertTrue(s.startsWith("ts=\"20"));
        assertTrue(s.contains("outcome=DENIED"));
        assertTrue(s.contains("principal=\"al ice  FORGED\""));
        assertTrue(e.getDetail().length() <= 512);
    }

    // ---------- protocol ----------
    @Test void protocolRejectsNullBatchAndNonObject() throws Exception {
        Harness h = new Harness();
        assertEquals(-32600, h.dispatcher.handle(null, alice()).path("error").path("code").asInt());
        ObjectNode batch = h.dispatcher.handle(h.mapper.readTree("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]"), alice());
        assertEquals(-32600, batch.path("error").path("code").asInt());
        assertTrue(batch.path("error").path("message").asText().contains("batch"));
        assertEquals(-32600, h.dispatcher.handle(h.mapper.readTree("\"hi\""), alice()).path("error").path("code").asInt());
        assertEquals(-32600, h.call("{\"jsonrpc\":\"2.0\",\"id\":1}", alice()).path("error").path("code").asInt());
    }

    @Test void initializeNegotiatesVersionAndReportsServerVersion() throws Exception {
        Harness h = new Harness();
        ObjectNode ok = h.call("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\"}}", alice());
        assertEquals("2025-03-26", ok.path("result").path("protocolVersion").asText());
        assertEquals("0.2.0", ok.path("result").path("serverInfo").path("version").asText());
        ObjectNode unknown = h.call("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}", alice());
        assertEquals("2025-11-25", unknown.path("result").path("protocolVersion").asText());
    }

    // ---------- parameter validation ----------
    @Test void missingAndNullParametersAreRejected() throws Exception {
        Harness h = new Harness();
        ObjectNode missing = h.call(callJson("queryOrders", "{}"), alice("order:read"));
        assertTrue(isError(missing));
        assertTrue(text(missing).contains("department"));
        ObjectNode explicitNull = h.call(callJson("queryOrders", "{\"department\":null}"), alice("order:read"));
        assertTrue(isError(explicitNull));
        ObjectNode noArgs = h.call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"queryOrders\"}}",
                alice("order:read"));
        assertTrue(isError(noArgs));
    }

    @Test void invalidWriteCallCreatesNoPendingConfirmation() throws Exception {
        Harness h = new Harness();
        assertTrue(isError(h.call(callJson("refundOrder", "{}"), alice("order:refund"))));
        assertTrue(isError(h.call(callJson("refundOrder", "{\"orderId\":\"42\"}"), alice("order:refund"))));
        assertTrue(isError(h.call(callJson("refundOrder", "{\"orderId\":1.5}"), alice("order:refund"))));
        assertTrue(isError(h.call(callJson("refundOrder", "{\"orderId\":42,\"extra\":1}"), alice("order:refund"))));
        assertEquals(0, h.confirmations.pendingCount());
        assertEquals(0, h.tools.refunds.get());
    }

    @Test void genericListAndDtoConversion() throws Exception {
        Harness h = new Harness();
        ObjectNode sum = h.call(callJson("sumIds", "{\"ids\":[1,2,3000000000]}"), alice("order:read"));
        assertFalse(isError(sum));
        assertEquals("3000000003", text(sum));
        assertTrue(isError(h.call(callJson("sumIds", "{\"ids\":[\"1\"]}"), alice("order:read"))));
        assertTrue(isError(h.call(callJson("sumIds", "{\"ids\":[1.5]}"), alice("order:read"))));

        ObjectNode dto = h.call(callJson("createOrder",
                "{\"order\":{\"sku\":\"A1\",\"quantity\":3,\"color\":\"RED\",\"address\":{\"city\":\"Jinan\",\"zip\":250000},\"tagIds\":[7,8],\"note\":\"n\"}}"),
                alice("order:read"));
        assertFalse(isError(dto), text(dto));
        assertEquals("A1x3", text(dto));
        ObjectNode unknownField = h.call(callJson("createOrder",
                "{\"order\":{\"sku\":\"A1\",\"quantity\":3,\"bogus\":1}}"), alice("order:read"));
        assertTrue(isError(unknownField));
        assertTrue(text(unknownField).contains("bogus"));
        ObjectNode badEnum = h.call(callJson("createOrder",
                "{\"order\":{\"sku\":\"A1\",\"quantity\":3,\"color\":\"SECRETVAL\"}}"), alice("order:read"));
        assertTrue(isError(badEnum));
        assertFalse(text(badEnum).contains("SECRETVAL"), "error must not echo the supplied value");
    }

    @Test void optionalAndNotRequiredParametersMayBeOmitted() throws Exception {
        Harness h = new Harness();
        ObjectNode r = h.call(callJson("paint",
                "{\"color\":\"GREEN\",\"day\":\"2026-12-25\",\"quotas\":{\"a\":1}}"), alice("order:read"));
        assertFalse(isError(r), text(r));
        assertEquals("GREEN/2026-12-25/1/-/null", text(r));
        ObjectNode full = h.call(callJson("paint",
                "{\"color\":\"RED\",\"day\":\"2026-12-25\",\"quotas\":{},\"label\":\"x\",\"pageSize\":20}"), alice("order:read"));
        assertEquals("RED/2026-12-25/0/x/20", text(full));
        // single Map parameter: unknown keys are the payload, not an error
        ObjectNode map = h.call(callJson("echoMap", "{\"anything\":1,\"goes\":2}"), alice("order:read"));
        assertEquals("2", text(map));
    }

    // ---------- schema ----------
    @Test void schemaIsRecursiveWithHintsAndDescriptions() throws Exception {
        Harness h = new Harness();
        ObjectNode list = h.call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}",
                alice("order:read", "order:refund"));
        Map<String, JsonNode> byName = new HashMap<String, JsonNode>();
        for (JsonNode t : list.path("result").path("tools")) byName.put(t.path("name").asText(), t);

        JsonNode order = byName.get("createOrder").path("inputSchema").path("properties").path("order");
        assertEquals("object", order.path("type").asText());
        assertEquals("string", order.path("properties").path("sku").path("type").asText());
        assertEquals("int64", order.path("properties").path("quantity").path("format").asText());
        assertEquals("RED", order.path("properties").path("color").path("enum").path(0).asText());
        assertEquals("Jinan".length() > 0, true);
        assertEquals("string", order.path("properties").path("address").path("properties").path("city").path("type").asText());
        assertEquals("integer", order.path("properties").path("tagIds").path("items").path("type").asText());
        assertTrue(order.path("properties").has("note"), "getter property included");

        JsonNode paint = byName.get("paint").path("inputSchema");
        assertEquals("date", paint.path("properties").path("day").path("format").asText());
        assertEquals("integer", paint.path("properties").path("quotas").path("additionalProperties").path("type").asText());
        assertEquals("page size", paint.path("properties").path("pageSize").path("description").asText());
        String required = paint.path("required").toString();
        assertTrue(required.contains("color"));
        assertFalse(required.contains("label"), "Optional is not required");
        assertFalse(required.contains("pageSize"), "@McpParam(required=false) is not required");

        JsonNode refundAnn = byName.get("refundOrder").path("annotations");
        assertFalse(refundAnn.path("readOnlyHint").asBoolean());
        assertTrue(refundAnn.path("destructiveHint").asBoolean());
        assertFalse(refundAnn.path("idempotentHint").asBoolean());
        JsonNode queryAnn = byName.get("queryOrders").path("annotations");
        assertTrue(queryAnn.path("readOnlyHint").asBoolean());
        assertFalse(queryAnn.path("destructiveHint").asBoolean());
        assertTrue(queryAnn.path("idempotentHint").asBoolean());

        // cyclic DTO terminates
        JsonNode walk = byName.get("walk").path("inputSchema").toString().contains("recursive")
                ? byName.get("walk") : null;
        assertNotNull(walk);

        assertEquals("Swagger summary wins", byName.get("swaggerTool").path("description").asText());
        assertEquals("Legacy swagger value", byName.get("legacySwaggerTool").path("description").asText());
        assertTrue(byName.get("generatedDescriptionTool").path("description").asText().contains("Generated description tool"));
    }

    // ---------- confirmation authorisation (dispatcher level) ----------
    @Test void detailRejectListAuditAuthorisationMatrix() throws Exception {
        Harness h = new Harness();
        String id = h.requestRefund();
        // no mcp:confirm
        assertThrows(SecurityException.class, () -> h.dispatcher.confirmationDetail(id, boss("order:refund")));
        assertThrows(SecurityException.class, () -> h.dispatcher.reject(id, boss("order:refund")));
        assertThrows(SecurityException.class, () -> h.dispatcher.listConfirmations(boss("order:refund")));
        assertThrows(SecurityException.class, () -> h.dispatcher.auditRecent(10, boss("order:refund")));
        assertThrows(SecurityException.class, () -> h.dispatcher.confirmationDetail(id, null));
        // mcp:confirm but no tool permission
        assertThrows(SecurityException.class, () -> h.dispatcher.confirmationDetail(id, boss("mcp:confirm")));
        assertThrows(SecurityException.class, () -> h.dispatcher.reject(id, boss("mcp:confirm")));
        assertEquals(0, h.dispatcher.listConfirmations(boss("mcp:confirm")).path("count").asInt());
        assertEquals(1, h.confirmations.pendingCount(), "failed reject must not remove the pending call");
        // full approver
        ObjectNode detail = h.dispatcher.confirmationDetail(id, boss("mcp:confirm", "order:refund"));
        assertEquals("refundOrder", detail.path("tool").asText());
        assertEquals("alice", detail.path("requester").asText());
        assertEquals(42, detail.path("arguments").path("orderId").asInt());
        assertTrue(detail.path("remainingSeconds").asLong() > 0);
        ObjectNode list = h.dispatcher.listConfirmations(boss("mcp:confirm", "order:refund"));
        assertEquals(1, list.path("count").asInt());
        assertEquals(id, list.path("confirmations").path(0).path("confirmationId").asText());
        // unknown id
        assertNull(h.dispatcher.confirmationDetail("nope", boss("mcp:confirm", "order:refund")));
        assertFalse(h.dispatcher.reject("nope", boss("mcp:confirm", "order:refund")));
        // reject works and audits with tool + requester
        assertTrue(h.dispatcher.reject(id, boss("mcp:confirm", "order:refund")));
        assertEquals(0, h.confirmations.pendingCount());
        boolean rejectedAudit = false;
        synchronized (h.audits) {
            for (McpAuditEvent e : h.audits) {
                if (e.getOutcome() == McpAuditEvent.Outcome.REJECTED) {
                    rejectedAudit = "refundOrder".equals(e.getToolName())
                            && e.getDetail().contains("requester=alice");
                }
            }
        }
        assertTrue(rejectedAudit);
        assertEquals(0, h.tools.refunds.get());
    }

    @Test void executeConfirmedRequiresConfirmPermission() throws Exception {
        Harness h = new Harness();
        String id = h.requestRefund();
        ObjectNode denied = h.dispatcher.executeConfirmed(id, boss("order:refund"));
        assertTrue(denied.path("isError").asBoolean());
        assertEquals(0, h.tools.refunds.get());
        assertEquals(1, h.confirmations.pendingCount());
        ObjectNode ok = h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund"));
        assertFalse(ok.path("isError").asBoolean());
        assertEquals(1, h.tools.refunds.get());
        assertTrue(h.hasOutcome(McpAuditEvent.Outcome.APPROVED));
        assertTrue(h.hasOutcome(McpAuditEvent.Outcome.CONFIRMED_EXECUTED));
    }

    @Test void principalDirectoryRechecksCurrentPermissions() throws Exception {
        Harness h = new Harness();
        String id = h.requestRefund();
        // alice's permission was revoked after the request
        h.dispatcher.setPrincipalDirectory(new McpPrincipalDirectory() {
            public Optional<McpPrincipal> findById(String principalId) {
                return Optional.of(new McpPrincipal(principalId, Collections.<String>emptySet()));
            }
        });
        ObjectNode denied = h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund"));
        assertTrue(denied.path("isError").asBoolean());
        assertEquals(0, h.tools.refunds.get());
        // directory back to empty = snapshot semantics, approval proceeds
        h.dispatcher.setPrincipalDirectory(new McpPrincipalDirectory() { });
        ObjectNode ok = h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund"));
        assertFalse(ok.path("isError").asBoolean());
        assertEquals(1, h.tools.refunds.get());
    }

    @Test void executionContextGetsRequesterAndAlwaysCleansUp() throws Exception {
        Harness h = new Harness();
        final List<String> events = Collections.synchronizedList(new ArrayList<String>());
        h.dispatcher.setExecutionContext(new McpExecutionContext() {
            public void before(McpPrincipal principal, McpToolDefinition tool) {
                events.add("before:" + principal.getId() + ":" + tool.getName());
            }
            public void after() { events.add("after"); }
        });
        String id = h.requestRefund();
        h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund"));
        assertEquals(Arrays.asList("before:alice:refundOrder", "after"), events);
        // after() also runs when the tool throws
        h.call(callJson("fail", "{}"), alice("order:read"));
        assertEquals(Arrays.asList("before:alice:refundOrder", "after", "before:alice:fail", "after"), events);
    }

    // ---------- audit failure behaviour ----------
    static class ToggleAuditLogger implements McpAuditLogger {
        volatile McpAuditEvent.Outcome failOn;
        final List<McpAuditEvent> events = Collections.synchronizedList(new ArrayList<McpAuditEvent>());
        public void log(McpAuditEvent e) {
            if (e.getOutcome() == failOn) throw new IllegalStateException("audit store down");
            events.add(e);
        }
    }

    @Test void auditFailureNeverBreaksOrRepeatsExecution() throws Exception {
        ToggleAuditLogger logger = new ToggleAuditLogger();
        Harness h = new Harness(new InMemoryMcpConfirmationService(), logger);
        // read-only: outcome audit fails, result still returned
        logger.failOn = McpAuditEvent.Outcome.ALLOWED;
        ObjectNode read = h.call(callJson("queryOrders", "{\"department\":\"sales\"}"), alice("order:read"));
        assertFalse(isError(read));
        // write: pending audit fails -> nothing queued
        logger.failOn = McpAuditEvent.Outcome.PENDING_CONFIRMATION;
        ObjectNode write = h.call(callJson("refundOrder", "{\"orderId\":42}"), alice("order:refund"));
        assertTrue(isError(write));
        assertEquals(0, h.confirmations.pendingCount());
        // intent audit fails at approval: not executed, pending kept for retry
        logger.failOn = null;
        String id = h.requestRefund();
        logger.failOn = McpAuditEvent.Outcome.APPROVED;
        ObjectNode denied = h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund"));
        assertTrue(denied.path("isError").asBoolean());
        assertEquals(0, h.tools.refunds.get());
        assertEquals(1, h.confirmations.pendingCount());
        // outcome audit fails after execution: result ok, executed exactly once
        logger.failOn = McpAuditEvent.Outcome.CONFIRMED_EXECUTED;
        ObjectNode ok = h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund"));
        assertFalse(ok.path("isError").asBoolean());
        assertEquals(1, h.tools.refunds.get());
        logger.failOn = null;
        ObjectNode again = h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund"));
        assertTrue(again.path("isError").asBoolean());
        assertEquals(1, h.tools.refunds.get(), "must not execute twice");
    }

    @Test void toolFailureAuditsExceptionTypeNotMessage() throws Exception {
        Harness h = new Harness();
        ObjectNode r = h.call(callJson("fail", "{}"), alice("order:read"));
        assertTrue(isError(r));
        assertFalse(text(r).contains("hunter2"));
        boolean found = false;
        synchronized (h.audits) {
            for (McpAuditEvent e : h.audits) {
                if (e.getOutcome() == McpAuditEvent.Outcome.ERROR) {
                    found = e.getDetail().contains("IllegalStateException") && !e.getDetail().contains("hunter2");
                }
            }
        }
        assertTrue(found);
    }

    @Test void concurrentDoubleApprovalExecutesOnce() throws Exception {
        final Harness h = new Harness();
        final String id = h.requestRefund();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicInteger successes = new AtomicInteger();
        for (int i = 0; i < threads; i++) {
            final int n = i;
            pool.submit(new Runnable() {
                public void run() {
                    try {
                        start.await();
                        ObjectNode r = h.dispatcher.executeConfirmed(id,
                                new McpPrincipal("boss" + n, new HashSet<String>(Arrays.asList("mcp:confirm", "order:refund"))));
                        if (!r.path("isError").asBoolean()) successes.incrementAndGet();
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(1, successes.get());
        assertEquals(1, h.tools.refunds.get());
    }

    // ---------- confirmation store ----------
    @Test void ttlExpiryWithFakeClock() throws Exception {
        MutableClock clock = new MutableClock(1000000L);
        Harness h = new Harness(new InMemoryMcpConfirmationService(clock), null);
        h.dispatcher.setClock(clock);
        String id = h.requestRefund();
        assertNotNull(h.dispatcher.confirmationDetail(id, boss("mcp:confirm", "order:refund")));
        clock.millis += 11 * 60 * 1000L;
        assertNull(h.dispatcher.confirmationDetail(id, boss("mcp:confirm", "order:refund")));
        assertFalse(h.dispatcher.reject(id, boss("mcp:confirm", "order:refund")));
        assertEquals(0, h.dispatcher.listConfirmations(boss("mcp:confirm", "order:refund")).path("count").asInt());
        assertTrue(h.dispatcher.executeConfirmed(id, boss("mcp:confirm", "order:refund")).path("isError").asBoolean());
        assertEquals(0, h.tools.refunds.get());
    }

    @Test void confirmationCapacityAndDeepCopy() throws Exception {
        InMemoryMcpConfirmationService service =
                new InMemoryMcpConfirmationService(new MutableClock(0L), 60000L, 2);
        McpToolScanner scanner = new McpToolScanner(Collections.<Object>singletonList(new Tools()));
        McpToolDefinition tool = scanner.getTool("refundOrder");
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode args = mapper.createObjectNode(); args.put("orderId", 42);
        McpConfirmationService.Confirmation c1 = service.request(alice("order:refund"), tool, args);
        args.put("orderId", 999); // mutating caller's node must not affect stored call
        assertEquals(42, service.peek(c1.getId()).getArguments().path("orderId").asInt());
        ObjectNode peeked = (ObjectNode) service.peek(c1.getId()).getArguments();
        peeked.put("orderId", 777); // mutating peeked copy must not affect stored call
        assertEquals(42, service.peek(c1.getId()).getArguments().path("orderId").asInt());
        service.request(alice("order:refund"), tool, args);
        assertThrows(IllegalStateException.class, () -> service.request(alice("order:refund"), tool, args));
        assertEquals(2, service.listPending().size());
        assertTrue(service.listPending().get(0).getCreatedAtMillis() >= 0);
        assertNotNull(service.approve(c1.getId()));
        assertNull(service.approve(c1.getId()), "approve is exactly-once");
    }

    // ---------- DoS limits / rate limit / disabled ----------
    @Test void oversizeAndTooDeepArgumentsDenied() throws Exception {
        Harness h = new Harness();
        h.dispatcher.setMaxArgumentsBytes(64);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 200; i++) sb.append('a');
        ObjectNode r = h.call(callJson("queryOrders", "{\"department\":\"" + sb + "\"}"), alice("order:read"));
        assertTrue(isError(r));
        assertTrue(h.hasOutcome(McpAuditEvent.Outcome.DENIED));

        Harness h2 = new Harness();
        h2.dispatcher.setMaxArgumentsDepth(4);
        ObjectNode deep = h2.call(callJson("echoMap", "{\"a\":{\"b\":{\"c\":{\"d\":{\"e\":1}}}}}"), alice("order:read"));
        assertTrue(isError(deep));
        assertTrue(text(deep).contains("deeper"));
    }

    @Test void resultTruncation() throws Exception {
        Harness h = new Harness();
        h.dispatcher.setMaxResultBytes(200);
        ObjectNode r = h.call(callJson("big", "{}"), alice("order:read"));
        assertFalse(isError(r));
        assertTrue(text(r).contains("[truncated"));
        assertTrue(text(r).getBytes("UTF-8").length <= 200);
    }

    @Test void rateLimitAndDisabledTools() throws Exception {
        Harness h = new Harness();
        h.dispatcher.setRateLimitPerMinute(2);
        assertFalse(isError(h.call(callJson("queryOrders", "{\"department\":\"s\"}"), alice("order:read"))));
        assertFalse(isError(h.call(callJson("queryOrders", "{\"department\":\"s\"}"), alice("order:read"))));
        ObjectNode third = h.call(callJson("queryOrders", "{\"department\":\"s\"}"), alice("order:read"));
        assertTrue(isError(third));
        assertTrue(text(third).contains("Rate limit"));
        assertTrue(h.hasOutcome(McpAuditEvent.Outcome.RATE_LIMITED));
        // a different principal has its own window
        assertFalse(isError(h.call(callJson("queryOrders", "{\"department\":\"s\"}"),
                new McpPrincipal("carol", new HashSet<String>(Arrays.asList("order:read"))))));

        Harness h2 = new Harness();
        h2.dispatcher.setDisabledTools("queryOrders, refundOrder");
        ObjectNode list = h2.call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}",
                alice("order:read", "order:refund"));
        assertFalse(list.toString().contains("queryOrders"));
        assertFalse(list.toString().contains("refundOrder"));
        assertTrue(isError(h2.call(callJson("queryOrders", "{\"department\":\"s\"}"), alice("order:read"))));
        assertTrue(isError(h2.call(callJson("refundOrder", "{\"orderId\":1}"), alice("order:refund"))));
        assertEquals(0, h2.confirmations.pendingCount());
    }

    @Test void auditRingBufferCappedAndQueryable() throws Exception {
        LoggingMcpAuditLogger logger = new LoggingMcpAuditLogger();
        for (int i = 0; i < 600; i++) {
            logger.log(new McpAuditEvent("alice", "t" + i, true, McpAuditEvent.Outcome.ALLOWED, "ok"));
        }
        assertEquals(500, logger.recent(1000).size());
        assertEquals("t100", logger.recent(1000).get(0).getToolName());
        Harness h = new Harness(new InMemoryMcpConfirmationService(), logger);
        h.call(callJson("queryOrders", "{\"department\":\"s\"}"), alice("order:read"));
        ObjectNode audit = h.dispatcher.auditRecent(10000, boss("mcp:confirm"));
        assertTrue(audit.path("count").asInt() <= 200, "limit capped at 200");
        assertEquals("queryOrders", audit.path("events").path(audit.path("count").asInt() - 1).path("tool").asText());
    }

    // ---------- scanner ----------
    @RestController
    static class DupA {
        @McpExposed(readOnly = true, permission = "x:read") public String same() { return "a"; }
    }
    @RestController
    static class DupB {
        @McpExposed(readOnly = true, permission = "x:read") public String same() { return "b"; }
        @McpExposed(name = "bad name!", readOnly = true, permission = "x:read") public String bad() { return "bad"; }
    }

    @Test void scannerCoversServiceAndComponentAndDegradesOnBadTools() {
        McpToolScanner scanner = new McpToolScanner(Arrays.<Object>asList(
                new ServiceTools(), new ComponentTools(), new DupA(), new DupB(), new DupA()));
        assertNotNull(scanner.getTool("servicePing"));
        assertNotNull(scanner.getTool("componentPing"));
        assertNotNull(scanner.getTool("same"), "duplicate name: first registration kept, startup not failed");
        assertNull(scanner.getTool("bad name!"), "illegal tool name skipped");
        // empty permission: registered but denied for everyone, even "*"
        Harness h = new Harness();
        assertNotNull(new McpToolScanner(Collections.<Object>singletonList(h.tools)).getTool("noPermission"));
    }

    @Test void emptyPermissionToolDeniedForEveryone() throws Exception {
        Harness h = new Harness();
        ObjectNode r = h.call(callJson("noPermission", "{}"),
                new McpPrincipal("root", new HashSet<String>(Arrays.asList("*"))));
        assertTrue(isError(r));
    }

    public interface Greeter { String greet(String name); }
    @Service
    static class GreeterImpl implements Greeter {
        @McpExposed(readOnly = true, permission = "greet:read")
        public String greet(String name) { return "hi " + name; }
    }

    @Test void jdkProxyAndCglibProxyToolsAreInvocable() throws Exception {
        // JDK dynamic proxy (interface-based): scanned method is on the impl class
        ProxyFactory jdk = new ProxyFactory();
        jdk.setTarget(new GreeterImpl());
        jdk.setInterfaces(Greeter.class);
        Object jdkProxy = jdk.getProxy();
        assertTrue(Proxy.isProxyClass(jdkProxy.getClass()));
        McpDispatcher d1 = dispatcherFor(jdkProxy);
        ObjectNode r1 = d1.handle(new ObjectMapper().readTree(callJson("greet", "{\"name\":\"jack\"}")),
                alice("greet:read"));
        assertFalse(isError(r1), text(r1));
        assertEquals("hi jack", text(r1));

        // CGLIB proxy (class-based)
        ProxyFactory cglib = new ProxyFactory();
        cglib.setTarget(new GreeterImpl());
        cglib.setProxyTargetClass(true);
        McpDispatcher d2 = dispatcherFor(cglib.getProxy());
        ObjectNode r2 = d2.handle(new ObjectMapper().readTree(callJson("greet", "{\"name\":\"jack\"}")),
                alice("greet:read"));
        assertEquals("hi jack", text(r2));
    }
    private McpDispatcher dispatcherFor(Object bean) {
        ObjectMapper mapper = new ObjectMapper();
        return new McpDispatcher(new McpToolScanner(Collections.singletonList(bean)),
                new McpToolInvoker(mapper), new DefaultMcpPermissionChecker(),
                new InMemoryMcpConfirmationService(), new LoggingMcpAuditLogger(), mapper);
    }

    @Test void contextRegisteredToolResolvesBeanAtCallTime() throws Exception {
        final AtomicInteger instances = new AtomicInteger();
        ApplicationContext context = (ApplicationContext) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{ApplicationContext.class},
                new InvocationHandler() {
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getBean".equals(method.getName())) {
                            instances.incrementAndGet();
                            return new GreeterImpl();
                        }
                        return null;
                    }
                });
        Method greet = GreeterImpl.class.getMethod("greet", String.class);
        McpToolDefinition tool = new McpToolDefinition("greet", "g", true, "greet:read",
                null, "greeter", context, greet, false, false);
        ObjectMapper mapper = new ObjectMapper();
        Object value = new McpToolInvoker(mapper).invoke(tool, mapper.readTree("{\"name\":\"jack\"}"));
        assertEquals("hi jack", value);
        assertEquals(1, instances.get(), "bean resolved via getBean at call time");
    }

    // ---------- controller ----------
    private HttpServletRequest httpRequest(final Map<String, String> headers) {
        return (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, new InvocationHandler() {
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getHeader".equals(method.getName())) return headers.get(args[0]);
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt.isPrimitive()) return 0;
                        return null;
                    }
                });
    }
    private Map<String, String> headers(String principal, String perms) {
        Map<String, String> h = new HashMap<String, String>();
        if (principal != null) h.put("X-Mcp-Principal", principal);
        if (perms != null) h.put("X-Mcp-Permissions", perms);
        h.put("Host", "localhost:8080");
        return h;
    }
    private McpGuardController controller(Harness h) {
        return new McpGuardController(h.dispatcher, new McpPrincipalResolver() {
            public McpPrincipal resolve(HttpServletRequest request) {
                String id = request.getHeader("X-Mcp-Principal");
                String perms = request.getHeader("X-Mcp-Permissions");
                Set<String> set = new HashSet<String>();
                if (perms != null) for (String p : perms.split(",")) if (!p.trim().isEmpty()) set.add(p.trim());
                return new McpPrincipal(id, set);
            }
        });
    }
    @Test void controllerStatusCodesAndJsonErrors() throws Exception {
        Harness h = new Harness();
        McpGuardController c = controller(h);
        String id = h.requestRefund();

        ResponseEntity<ObjectNode> forbidden = c.detail(id, httpRequest(headers("boss", "order:refund")));
        assertEquals(403, forbidden.getStatusCodeValue());
        assertTrue(forbidden.getBody().has("error"));
        assertTrue(forbidden.getBody().has("hint"));

        ResponseEntity<ObjectNode> notFound = c.detail("nope", httpRequest(headers("boss", "mcp:confirm,order:refund")));
        assertEquals(404, notFound.getStatusCodeValue());
        assertTrue(notFound.getBody().has("error"));

        assertEquals(403, c.list(httpRequest(headers("alice", "order:refund"))).getStatusCodeValue());
        ResponseEntity<ObjectNode> list = c.list(httpRequest(headers("boss", "mcp:confirm,order:refund")));
        assertEquals(200, list.getStatusCodeValue());
        assertEquals(1, list.getBody().path("count").asInt());

        assertEquals(403, c.audit(50, httpRequest(headers("alice", "order:read"))).getStatusCodeValue());
        assertEquals(200, c.audit(50, httpRequest(headers("boss", "mcp:confirm"))).getStatusCodeValue());

        // self-approval -> 403 JSON
        assertEquals(403, c.approve(id, httpRequest(headers("alice", "mcp:confirm,order:refund"))).getStatusCodeValue());
        // approve unknown -> 404; approve without confirm -> 403
        assertEquals(404, c.approve("nope", httpRequest(headers("boss", "mcp:confirm,order:refund"))).getStatusCodeValue());
        assertEquals(403, c.approve(id, httpRequest(headers("boss", "order:refund"))).getStatusCodeValue());
        assertEquals(0, h.tools.refunds.get());

        // reject: cross-origin -> 403, then proper reject -> 200
        Map<String, String> cross = headers("boss", "mcp:confirm,order:refund");
        cross.put("Origin", "http://evil.example");
        assertEquals(403, c.reject(id, httpRequest(cross)).getStatusCodeValue());
        assertEquals(1, h.confirmations.pendingCount());
        ResponseEntity<ObjectNode> rejected = c.reject(id, httpRequest(headers("boss", "mcp:confirm,order:refund")));
        assertEquals(200, rejected.getStatusCodeValue());
        assertEquals("rejected", rejected.getBody().path("status").asText());
        assertEquals(404, c.reject(id, httpRequest(headers("boss", "mcp:confirm,order:refund"))).getStatusCodeValue());

        // reject endpoint consumes JSON
        Method reject = McpGuardController.class.getMethod("reject", String.class, HttpServletRequest.class);
        PostMapping mapping = reject.getAnnotation(PostMapping.class);
        assertEquals("application/json", mapping.consumes()[0]);
    }

    @Test void controllerResolverReturningNullDoesNotNpe() throws Exception {
        Harness h = new Harness();
        String id = h.requestRefund();
        McpGuardController c = new McpGuardController(h.dispatcher, new McpPrincipalResolver() {
            public McpPrincipal resolve(HttpServletRequest request) { return null; }
        });
        assertEquals(403, c.detail(id, httpRequest(headers(null, null))).getStatusCodeValue());
        assertEquals(403, c.list(httpRequest(headers(null, null))).getStatusCodeValue());
    }

    // ---------- body size filter ----------
    private HttpServletRequest bodyRequest(final byte[] body, final long contentLength) {
        return (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, new InvocationHandler() {
                    public Object invoke(Object proxy, Method method, Object[] args) throws Exception {
                        if ("getContentLengthLong".equals(method.getName())) return contentLength;
                        if ("getCharacterEncoding".equals(method.getName())) return "UTF-8";
                        if ("getInputStream".equals(method.getName())) {
                            final ByteArrayInputStream in = new ByteArrayInputStream(body);
                            return new ServletInputStream() {
                                public int read() { return in.read(); }
                                public int read(byte[] b, int off, int len) { return in.read(b, off, len); }
                                public boolean isFinished() { return in.available() == 0; }
                                public boolean isReady() { return true; }
                                public void setReadListener(javax.servlet.ReadListener l) { }
                            };
                        }
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt.isPrimitive()) return 0;
                        return null;
                    }
                });
    }
    static class FakeResponse {
        int status;
        final StringWriter body = new StringWriter();
        final HttpServletResponse proxy;
        FakeResponse() {
            proxy = (HttpServletResponse) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{HttpServletResponse.class}, new InvocationHandler() {
                        public Object invoke(Object p, Method method, Object[] args) {
                            String name = method.getName();
                            if ("setStatus".equals(name)) status = (Integer) args[0];
                            else if ("getWriter".equals(name)) return new PrintWriter(body);
                            else if ("isCommitted".equals(name)) return false;
                            else if ("reset".equals(name)) { body.getBuffer().setLength(0); }
                            Class<?> rt = method.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt.isPrimitive()) return 0;
                            return null;
                        }
                    });
        }
    }

    @Test void bodySizeFilterRejectsOversize() throws Exception {
        MaxBodySizeFilter filter = new MaxBodySizeFilter(16);
        final AtomicInteger chainCalls = new AtomicInteger();
        FilterChain chain = new FilterChain() {
            public void doFilter(ServletRequest request, ServletResponse response) throws java.io.IOException {
                chainCalls.incrementAndGet();
                ServletInputStream in = ((HttpServletRequest) request).getInputStream();
                byte[] buf = new byte[8];
                while (in.read(buf) >= 0) { /* drain */ }
            }
        };
        // declared Content-Length over cap: rejected before the chain
        FakeResponse r1 = new FakeResponse();
        filter.doFilter(bodyRequest(new byte[100], 100), r1.proxy, chain);
        assertEquals(413, r1.status);
        assertTrue(r1.body.toString().contains("\"error\""));
        assertEquals(0, chainCalls.get());
        // chunked (no length): counting stream trips mid-read -> 413
        FakeResponse r2 = new FakeResponse();
        filter.doFilter(bodyRequest(new byte[100], -1), r2.proxy, chain);
        assertEquals(413, r2.status);
        // under cap passes through
        FakeResponse r3 = new FakeResponse();
        filter.doFilter(bodyRequest("{\"ok\":true}".getBytes("UTF-8"), 11), r3.proxy, chain);
        assertEquals(0, r3.status);
        assertEquals(2, chainCalls.get());
    }
}
