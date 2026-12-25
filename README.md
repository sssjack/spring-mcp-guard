# 🛡️ spring-mcp-guard

[![CI](https://github.com/sssjack/spring-mcp-guard/actions/workflows/ci.yml/badge.svg)](https://github.com/sssjack/spring-mcp-guard/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/sssjack/spring-mcp-guard)](https://github.com/sssjack/spring-mcp-guard/releases)

**Deny-by-default MCP exposure for existing Spring Boot 2.7 (Boot 3 on roadmap) applications.**

[简体中文](README.zh-CN.md) · [日本語](README.ja.md) · [Website](https://sssjack.github.io/spring-mcp-guard/)

> **1-minute demo:** download [spring-mcp-guard-demo-0.2.0.jar](https://github.com/sssjack/spring-mcp-guard/releases/download/v0.2.0/spring-mcp-guard-demo-0.2.0.jar), run `java -jar spring-mcp-guard-demo-0.2.0.jar` (JDK 8+), open http://localhost:8080

![Architecture](docs/assets/architecture.svg)

Your internal system already has controllers, login and RBAC. AI agents want to call them via MCP.
The dangerous shortcut is exposing **every** endpoint and bolting auth on later.
spring-mcp-guard flips the default: **nothing is exposed until you annotate it**, read-only and write
tools are distinguished, your existing permissions are reused, writes wait for a second human, and
every `tools/call` outcome is audit-logged.

## Why

- Spring AI's MCP starter ships without authentication by default; security is left to the app.
- springdoc's MCP integration is opt-in now and ships a Dashboard, but its current line targets
  Spring Boot 4 — legacy Boot 2.7 systems are left out (see comparison below).
- The official MCP Java SDK (`io.modelcontextprotocol.sdk:mcp`, 2.2.1 as of 2026-12-25) requires
  Java 17+, excluding Java 8 / Boot 2.7 estates. This project therefore implements the MCP protocol
  subset (`initialize` / `ping` / `tools/list` / `tools/call`, JSON-RPC 2.0 over HTTP) directly,
  with zero SDK dependency and Java 8 bytecode.

**Where this project differs:** it is built for the Boot 2.7 / Java 8 installed base, filters
`tools/list` and every call by your **in-app RBAC**, and requires **two-person confirmation** for
writes — the approver must differ from the requester and hold both `mcp:confirm` and the tool's own
permission.

## How it compares

| Capability | spring-mcp-guard | Spring AI MCP starter | springdoc MCP | api2mcp4j | Kong / Cloudflare MCP gateway |
|---|---|---|---|---|---|
| Spring Boot 2.7 / Java 8 legacy | ✅ | ❌ (Boot 3+/Java 17) | ❌ (Boot 4 line) | ❌ (Java 17 / Boot 4, no Boot 2.7) | n/a (gateway) |
| Deny-by-default allowlist | ✅ annotation-only | ⚠️ manual tool registration | ✅ opt-in | ❌ auto-convert | ⚠️ route-level |
| tools/list filtered by caller permission | ✅ in-app RBAC | ❌ | ❌ no in-app RBAC | ❌ | ⚠️ edge only |
| Reuse in-app RBAC + data scope | ✅ SPI | ❌ build your own | ❌ | ❌ | ❌ (edge auth only) |
| Write ops need human confirmation | ✅ two-person (approver ≠ requester, dual permission) | ❌ | ⚠️ mutating ops need approval by default, but self-approval possible | ❌ | ❌ |
| Audit log | ✅ every `tools/call` outcome, SPI | ❌ | ✅ structured, masked audit | ❌ | ⚠️ gateway logs |

Comparison based on public docs/research as of 2026-12-25; corrections welcome via issues.

## Quick start

> ⚠️ **Not on Maven Central yet.** The coordinates below do not resolve from Central today.
> First install the starter into your local repository (or grab the starter jar from
> [Releases](https://github.com/sssjack/spring-mcp-guard/releases) and install it with
> `install:install-file`, shown below). Maven Central publication is on the roadmap.

```bash
git clone https://github.com/sssjack/spring-mcp-guard.git && cd spring-mcp-guard && mvn install -DskipTests
```

Then add the starter to your app. Your app must already have `spring-boot-starter-web`
(the starter brings Spring MVC/Jackson transitively, but not an embedded servlet container):

```xml
<dependency>
  <groupId>io.github.sssjack</groupId>
  <artifactId>spring-mcp-guard-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

```groovy
// Gradle (after the same local install; or publish to your internal repository)
implementation 'io.github.sssjack:spring-mcp-guard-spring-boot-starter:0.2.0'
```

Installing a downloaded release jar instead of building from source:

```bash
mvn install:install-file -Dfile=spring-mcp-guard-spring-boot-starter-0.2.0.jar \
  -DgroupId=io.github.sssjack -DartifactId=spring-mcp-guard-spring-boot-starter \
  -Dversion=0.2.0 -Dpackaging=jar
```

Verified JDK range: CI builds and tests on **JDK 8 and JDK 17** (bytecode target 1.8,
Spring Boot 2.7.18). Other JDKs are expected to work but are not CI-verified.

Compile your app with `-parameters` so argument names are available for the tool schema
(the demo/parent POM already does; your own project needs it too):

```xml
<!-- Maven, in your project's pom.xml -->
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-compiler-plugin</artifactId>
  <configuration><parameters>true</parameters></configuration>
</plugin>
```

```groovy
// Gradle, in your project's build.gradle
tasks.withType(JavaCompile).configureEach { options.compilerArgs << '-parameters' }
```

Annotate only what agents may call. Methods on `@RestController`/`@Controller` **and on
`@Service` beans** can be annotated; use `@McpParam` to describe a parameter or mark it
`required = false` (parameters are required and non-null by default; `Optional<T>` is
always optional):

```java
import io.github.sssjack.mcpguard.annotation.McpExposed;
import io.github.sssjack.mcpguard.annotation.McpParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class OrderController {

    @McpExposed(description = "Query orders of one department",
                readOnly = true, permission = "order:read")
    public List<Order> queryOrders(
            @McpParam(description = "Department name, e.g. sales") String department) {
        /* existing logic */
    }

    @McpExposed(description = "Refund one order",
                readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) { /* existing logic */ }

    // No annotation -> invisible to MCP clients. Ever.
    public String internalAdminStats() { /* ... */ }
}
```

### Wire up identity (required — default is deny-all)

Out of the box every caller is anonymous and denied. Pick one:

**(a) Local try-out only:** trust identity headers.

```properties
# ⚠️ LOCAL DEMO ONLY. Anyone who can reach the app can forge these headers and
# become any user with any permissions. Never enable on a shared/production
# deployment unless a trusted gateway strips and re-sets them after auth.
spring.mcp.guard.trust-headers=true
```

Callers then send `X-Mcp-Principal: alice` and `X-Mcp-Permissions: order:read,order:refund`.

**(b) Production:** register one `McpPrincipalResolver` bean backed by your existing login.
This example reads Spring Security's `SecurityContext`; a session-based variant reads the
user id/permissions from `request.getSession()` instead. Compile-checked Sa-Token and
Spring Security versions live in [`examples/identity-examples`](examples/identity-examples).

```java
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.Set;

@Component
public class SecurityMcpPrincipalResolver implements McpPrincipalResolver {

    @Override
    public McpPrincipal resolve(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {
            return McpPrincipal.anonymous();
        }
        Set<String> permissions = new HashSet<String>();
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if (authority.getAuthority() != null) {
                permissions.add(authority.getAuthority());
            }
        }
        return new McpPrincipal(auth.getName(), permissions);
    }
}
```

That's it. `POST /mcp` now serves MCP JSON-RPC.

### Try it with curl (against the demo, header-trust mode)

> Windows note: in PowerShell, `curl` is an alias for `Invoke-WebRequest` and the quoting
> below will not work as-is. Use `curl.exe` (bundled with Windows 10+) or Git Bash.

1. `tools/list` — only tools alice may use are listed:

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read,order:refund' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

Expected (abridged):

```json
{"jsonrpc":"2.0","id":1,"result":{"tools":[
  {"name":"queryOrders","description":"Query orders of one department (read-only)",
   "inputSchema":{"type":"object","properties":{"department":{"type":"string"}},
                  "required":["department"],"additionalProperties":false},
   "annotations":{"readOnlyHint":true}},
  {"name":"refundOrder","description":"Refund one order (write, needs human confirmation)",
   "inputSchema":{"type":"object","properties":{"orderId":{"type":"integer"}},
                  "required":["orderId"],"additionalProperties":false},
   "annotations":{"readOnlyHint":false}}]}}
```

2. `tools/call` a write tool — it does **not** execute; you get a `confirmationId`:

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read,order:refund' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call",
       "params":{"name":"refundOrder","arguments":{"orderId":1001}}}'
```

Expected:

```json
{"jsonrpc":"2.0","id":2,"result":{
  "content":[{"type":"text",
    "text":"Write operation requires human confirmation. confirmationId=<id>"}],
  "isError":false,"confirmationId":"<id>","status":"pending"}}
```

3. A **different** person approves. The approver must hold **both** `mcp:confirm` and the
tool's own permission (`order:refund` here); alice approving her own call is rejected:

```bash
curl -X POST localhost:8080/mcp/confirmations/<id>/approve \
  -H 'Content-Type: application/json' -d '{}' \
  -H 'X-Mcp-Principal: bob' -H 'X-Mcp-Permissions: mcp:confirm,order:refund'
```

Expected:

```json
{"content":[{"type":"text","text":"Order 1001 refunded"}],"isError":false}
```

## Configuration

All properties live under `spring.mcp.guard` (IDE completion metadata ships in the starter jar):

| Property | Default | Meaning |
|---|---|---|
| `spring.mcp.guard.enabled` | `true` | Master switch; `false` registers no MCP endpoints/scanning. |
| `spring.mcp.guard.trust-headers` | `false` | Trust `X-Mcp-Principal`/`X-Mcp-Permissions` headers. Demo/trusted-gateway only — see warning above. |
| `spring.mcp.guard.max-body-bytes` | `262144` (256 KB) | Max `POST /mcp` request body size; larger requests are rejected before dispatch. |
| `spring.mcp.guard.max-arguments-bytes` | `65536` (64 KB) | Max size of the `tools/call` arguments object. |
| `spring.mcp.guard.max-result-bytes` | `262144` (256 KB) | Max tool result size returned to the client. A size cap, **not** redaction. |
| `spring.mcp.guard.rate-limit-per-minute` | `300` | Per-principal `tools/call` limit per minute; `0` disables. |
| `spring.mcp.guard.disabled-tools` | *(empty)* | Comma-separated tool names disabled at runtime: hidden from `tools/list`, rejected on `tools/call`. Emergency kill-switch without redeploying annotations. |

## Endpoints

| Endpoint | Who may call it | Purpose |
|---|---|---|
| `POST /mcp` | Authenticated principal | MCP JSON-RPC: `initialize` / `ping` / `tools/list` (filtered by caller permission) / `tools/call` (per-tool permission; writes return a `confirmationId`). |
| `GET /mcp/confirmations` | `mcp:confirm` | List pending write calls awaiting approval. |
| `GET /mcp/confirmations/{id}` | `mcp:confirm` **and** the tool's permission | Pending-call detail (tool, requester, arguments) for the approver. |
| `POST /mcp/confirmations/{id}/approve` | `mcp:confirm` **and** the tool's permission, approver ≠ requester | Execute the pending write call. |
| `POST /mcp/confirmations/{id}/reject` | `mcp:confirm` **and** the tool's permission, approver ≠ requester | Discard the pending write call. |
| `GET /mcp/audit` | `mcp:confirm` | Query recent audit events (see audit scope below). |

Pending confirmations expire after 10 minutes. The default confirmation store is in-memory;
swap in a DB-backed `McpConfirmationService` bean for production/multi-instance use.

## Security model

```mermaid
flowchart LR
  A[AI agent] -->|POST /mcp| G[spring-mcp-guard]
  G -->|tools/list| F[Only permitted tools]
  G -->|read-only call| R[RBAC check] --> M[Your method]
  G -->|write call| P[Pending confirmation] -->|second human approves| M
  G --> L[Audit: allowed / denied / pending / executed / rejected / error]
```

- **Permission SPI** — replace the `McpPermissionChecker` bean to reuse Sa-Token / Shiro / Spring
  Security / RuoYi data-scope. Default: deny anonymous, require the tool's declared permission.
  Always declare a `permission` on `@McpExposed`; empty means denied (fail-closed).
- **Principal SPI** — replace `McpPrincipalResolver` with your login session (see Quick start).
  Header trust is off by default.
- **Two-person confirmation** — a write call executes only after approval by a principal who
  (1) is not the requester and (2) holds **both** `mcp:confirm` and the tool's own permission.
  Holding only one of the two is not enough, for detail/approve/reject alike.
- **Requester permission snapshot** — a pending call stores the requester's permissions as they
  were at request time, and approval re-checks against that snapshot. If a user's permissions
  can be revoked while a call is pending and you need revocation to take effect immediately,
  provide a `McpPrincipalDirectory` bean so approval re-fetches the requester's current
  permissions instead of trusting the snapshot.
- **Execution context — read this before relying on "current user" in business code.** A
  confirmed write executes inside the *approver's* HTTP request, so thread-bound state such as
  Spring Security's `SecurityContext`, Sa-Token's login context, or session attributes reflects
  the approver (or nobody, for read-only calls made without your web login) — **not** the
  original requester. If your business methods read such ThreadLocal state, implement the
  `McpExecutionContext` SPI: `before(principal, tool)` is called with the *requester's*
  principal (for confirmed writes too) so you can install your login/tenant/data-scope
  context from it, and `after()` (always called, in a `finally`) clears it. Write
  data-scope/ownership checks against that principal, not against whatever your web
  framework thinks the current user is.
- **Mass assignment / return-value hygiene** — tool arguments are bound onto your method
  parameters/DTO fields, so an agent can set any field you expose: use narrow input DTOs,
  validate ownership and data scope inside the method, and never bind straight onto JPA
  entities. Symmetrically, return DTOs with secrets/PII stripped; `max-result-bytes` caps
  size but does not redact anything.
- **Audit scope** — the audit log records the outcome of every `tools/call`
  (allowed/denied/pending/confirmed-executed/rejected/error), queryable via `GET /mcp/audit`.
  It is not a general HTTP access log: `initialize`/`ping`/`tools/list` and confirmation
  browsing are outside its scope. Default writes to the application log via the
  `McpAuditLogger` SPI; swap in DB/ELK as needed.
- Disable everything with `spring.mcp.guard.enabled=false`.

## Sa-Token / RuoYi-style permission codes

If your system already uses Sa-Token with RuoYi-style codes (`system:user:list`,
`order:refund`, …), no translation layer is needed: declare the same codes in
`@McpExposed(permission = "...")` and return them from your resolver. The MCP client sends
the Sa-Token token in the header named by `sa-token.token-name` (default `satoken`), exactly
like your web frontend; Sa-Token's filter binds the request context and
`StpUtil.getPermissionList()` yields the caller's codes. Grant approvers both `mcp:confirm`
(add it as a menu/permission code in your RBAC tables) and the tool's own code.
Compile-checked example: [`examples/identity-examples`](examples/identity-examples)
(`cn.dev33:sa-token-spring-boot-starter:1.46.0`, Java 8 bytecode, targets Boot 2.7.18).
Remember the execution-context warning above: inside a confirmed write, `StpUtil` reflects
the approver; implement `McpExecutionContext.before(...)` to re-establish the requester's
Sa-Token login context if your business code reads `StpUtil`.

## Run the demo

Each [GitHub Release](https://github.com/sssjack/spring-mcp-guard/releases) contains:

- `spring-mcp-guard-demo-0.2.0.jar` — runnable demo (JDK 8+):
  [direct download](https://github.com/sssjack/spring-mcp-guard/releases/download/v0.2.0/spring-mcp-guard-demo-0.2.0.jar)
- `spring-mcp-guard-spring-boot-starter-0.2.0.jar` — the starter, for `install:install-file`
- `spring-mcp-guard-0.2.0.zip` — both jars + `run-demo.sh` / `run-demo.bat` + READMEs + LICENSE
- `spring-mcp-guard-0.2.0.sha256` — checksums

```bash
# Unzip, then (script locates the jar next to itself, checks java, prints the URL):
./run-demo.sh        # macOS / Linux
run-demo.bat         # Windows (double-click works too)
# Or directly, any OS:
java -jar spring-mcp-guard-demo-0.2.0.jar
```

Open http://localhost:8080 — responsive UI, works in iOS Safari / Android browsers on your LAN
(`http://<your-pc-ip>:8080`). If startup says port 8080 is already in use, stop the other
process or run with `--server.port=8081`. There is no native iOS/Windows app; the demo and
website are web-based by design. Or build from source: `mvn package` then run
`examples/demo/target/*.jar`.

## Compatibility notes

- Bytecode targets Java 8; developed/tested on Spring Boot 2.7.18; CI verifies JDK 8 and 17.
- Boot 3: auto-configuration registration (`AutoConfiguration.imports`) is included, but the servlet
  API moved from `javax.*` to `jakarta.*`; the two web classes need that import swap. A dedicated
  Boot 3 module is on the roadmap — not yet verified, don't assume it just works.
- Protocol subset only: no resources/prompts/sampling yet; Streamable HTTP session semantics are
  simplified (stateless POST). SSE/stdio transports are roadmap items.

## Roadmap

- [ ] Spring Boot 3 / jakarta module (verified)
- [ ] DB-backed confirmation + audit implementations
- [x] Sa-Token / Spring Security principal resolver examples (`examples/identity-examples`)
- [ ] SSE transport, resources & prompts
- [ ] Maven Central publication (pending maintainer account setup)

## License

[MIT](LICENSE)
