# 🛡️ spring-mcp-guard

**Deny-by-default MCP exposure for existing Spring Boot 2.7 (Boot 3 on roadmap) applications.**

[简体中文](README.zh-CN.md) · [日本語](README.ja.md) · [Website](https://sssjack.github.io/spring-mcp-guard/)

![Architecture](docs/assets/architecture.svg)

Your internal system already has controllers, login and RBAC. AI agents want to call them via MCP.
The dangerous shortcut is exposing **every** endpoint and bolting auth on later.
spring-mcp-guard flips the default: **nothing is exposed until you annotate it**, read-only and write
tools are distinguished, your existing permissions are reused, writes wait for a human, and every
call is audit-logged.

## Why

- Spring AI's MCP starter ships without authentication by default; security is left to the app.
- springdoc's MCP integration historically exposed all endpoints by default (later changed to opt-in)
  and its current line targets Spring Boot 4 — legacy Boot 2.7 systems are left out.
- The official MCP Java SDK (`io.modelcontextprotocol.sdk:mcp`, 2.2.1 as of 2026-12-25) requires
  Java 17+, excluding Java 8 / Boot 2.7 estates. This project therefore implements the MCP protocol
  subset (`initialize` / `ping` / `tools/list` / `tools/call`, JSON-RPC 2.0 over HTTP) directly,
  with zero SDK dependency and Java 8 bytecode.

## How it compares

| Capability | spring-mcp-guard | Spring AI MCP starter | springdoc MCP | api2mcp4j | Kong / Cloudflare MCP gateway |
|---|---|---|---|---|---|
| Spring Boot 2.7 / Java 8 legacy | ✅ | ❌ (Boot 3+/Java 17) | ❌ (Boot 4 line) | ⚠️ partial | n/a (gateway) |
| Deny-by-default allowlist | ✅ annotation-only | ⚠️ manual tool registration | ⚠️ opt-in (newer versions) | ❌ auto-convert | ⚠️ route-level |
| Reuse in-app RBAC + data scope | ✅ SPI | ❌ build your own | ❌ | ❌ | ❌ (edge auth only) |
| Write ops need human confirmation | ✅ built-in | ❌ | ❌ | ❌ | ❌ |
| Full audit log of every call | ✅ built-in SPI | ❌ | ⚠️ (had unmasked credentials issue) | ❌ | ⚠️ gateway logs |
| tools/list filtered by caller permission | ✅ | ❌ | ❌ | ❌ | ⚠️ |

Comparison based on public docs/research as of 2026-12-25; corrections welcome via issues.

## Quick start

Add the starter (build from source or grab the jar from [Releases](https://github.com/sssjack/spring-mcp-guard/releases)):

```xml
<dependency>
  <groupId>io.github.sssjack</groupId>
  <artifactId>spring-mcp-guard-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Not on Maven Central yet: run `mvn install -DskipTests` once to install the starter into your local repository, then the dependency resolves.

Annotate only what agents may call:

```java
@RestController
public class OrderController {

    @McpExposed(description = "Query orders of one department",
                readOnly = true, permission = "order:read")
    public List<Order> queryOrders(String department) { /* existing logic */ }

    @McpExposed(description = "Refund one order",
                readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) { /* existing logic */ }

    // No annotation -> invisible to MCP clients. Ever.
    public String internalAdminStats() { /* ... */ }
}
```

That's it. `POST /mcp` now serves MCP JSON-RPC. Compile with `-parameters` so argument names are
available (the demo/parent POM already does).

## Security model

```mermaid
flowchart LR
  A[AI agent] -->|POST /mcp| G[spring-mcp-guard]
  G -->|tools/list| F[Only permitted tools]
  G -->|read-only call| R[RBAC check] --> M[Your method]
  G -->|write call| P[Pending confirmation] -->|human approves| M
  G --> L[Audit log: allowed / denied / pending / executed / error]
```

- **Permission SPI** — replace `McpPermissionChecker` bean to reuse Sa-Token / Shiro / Spring
  Security / RuoYi data-scope. Default: deny anonymous, require the tool's declared permission.
- **Principal SPI** — replace `McpPrincipalResolver` with your login session. The default header
  resolver (`X-Mcp-Principal`, `X-Mcp-Permissions`) is for demos / trusted gateways only.
- **Confirmation SPI** — write calls return a `confirmationId` and execute only after
  `POST /mcp/confirmations/{id}/approve` by a principal holding `mcp:confirm`.
  Default store is in-memory; swap in a DB-backed bean for production.
- **Audit SPI** — every outcome (allowed/denied/pending/confirmed-executed/rejected/error) is logged.
  Default writes to the application log; swap in DB/ELK as needed.
- Disable everything with `spring.mcp.guard.enabled=false.
- Header trust is **off by default** (all callers anonymous = denied). Enable `spring.mcp.guard.trust-headers=true` only behind a gateway that sets headers after auth — the demo does this, production must not expose it directly. Approver must differ from requester; pending confirmations expire after 10 minutes.`.

## Run the demo

```bash
# macOS / Linux
java -jar spring-mcp-guard-demo-0.1.0.jar
# Windows (PowerShell / cmd) — same command, JDK 8+ required
java -jar spring-mcp-guard-demo-0.1.0.jar
```

Open http://localhost:8080 — responsive UI, works in iOS Safari / Android browsers on your LAN
(`http://<your-pc-ip>:8080`). There is no native iOS/Windows app; the demo and website are web-based
by design. Or build from source: `mvn package` then run `examples/demo/target/*.jar`.

Try it with curl:

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

## Compatibility notes

- Bytecode targets Java 8; developed/tested on Spring Boot 2.7.18.
- Boot 3: auto-configuration registration (`AutoConfiguration.imports`) is included, but the servlet
  API moved from `javax.*` to `jakarta.*`; the two web classes need that import swap. A dedicated
  Boot 3 module is on the roadmap — not yet verified, don't assume it just works.
- Protocol subset only: no resources/prompts/sampling yet; Streamable HTTP session semantics are
  simplified (stateless POST). SSE/stdio transports are roadmap items.

## Roadmap

- [ ] Spring Boot 3 / jakarta module (verified)
- [ ] DB-backed confirmation + audit implementations
- [ ] Sa-Token / Spring Security principal resolver examples
- [ ] SSE transport, resources & prompts
- [ ] Maven Central publication

## License

[MIT](LICENSE)
