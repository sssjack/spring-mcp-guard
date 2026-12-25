# 🛡️ spring-mcp-guard

[![CI](https://github.com/sssjack/spring-mcp-guard/actions/workflows/ci.yml/badge.svg)](https://github.com/sssjack/spring-mcp-guard/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/sssjack/spring-mcp-guard)](https://github.com/sssjack/spring-mcp-guard/releases)

**为存量 Spring Boot 2.7 (Boot 3 on roadmap) 系统提供「默认拒绝」的 MCP 安全暴露。**

[English](README.md) · [日本語](README.ja.md) · [官网](https://sssjack.github.io/spring-mcp-guard/)

> **1 分钟跑 demo：** 下载 [spring-mcp-guard-demo-0.2.0.jar](https://github.com/sssjack/spring-mcp-guard/releases/download/v0.2.0/spring-mcp-guard-demo-0.2.0.jar)，运行 `java -jar spring-mcp-guard-demo-0.2.0.jar`（需 JDK 8+），打开 http://localhost:8080

![架构图](docs/assets/architecture.svg)

你的内部系统已经有 Controller、登录和 RBAC，AI agent 想通过 MCP 调用它们。
危险的捷径是把**所有**端点一键暴露、事后再补认证。
spring-mcp-guard 把默认值翻过来：**不标注就不暴露**，只读/写工具分开，
复用你现有的权限，写操作等第二个人确认，每次 `tools/call` 的结局全量审计。

## 为什么做

- Spring AI 的 MCP starter 默认无认证，安全要应用自己做。
- springdoc 的 MCP 集成现在已是 opt-in 且带 Dashboard，但当前版本线只对应
  Spring Boot 4，存量 Boot 2.7 系统走不了（详见下方对比）。
- 官方 MCP Java SDK（`io.modelcontextprotocol.sdk:mcp`，2026-12-25 核查为 2.2.1）要求
  Java 17+，Java 8 / Boot 2.7 存量系统被排除。本项目因此直接实现 MCP 协议子集
  （`initialize` / `ping` / `tools/list` / `tools/call`，JSON-RPC 2.0 over HTTP），
  零 SDK 依赖、Java 8 字节码。

**本项目的差异点：** 面向 Boot 2.7 / Java 8 存量系统，`tools/list` 与每次调用都按
**应用内 RBAC** 过滤，写操作**双人确认**——批准人必须与请求人不同，且同时持有
`mcp:confirm` 与工具自身权限。

## 与竞品对比

| 能力 | spring-mcp-guard | Spring AI MCP starter | springdoc MCP | api2mcp4j | Kong / Cloudflare MCP 网关 |
|---|---|---|---|---|---|
| Spring Boot 2.7 / Java 8 存量 | ✅ | ❌（Boot 3+/Java 17） | ❌（Boot 4 线） | ❌（需 Java 17 / Boot 4，不支持 Boot 2.7） | 不适用（网关层） |
| 默认拒绝白名单 | ✅ 仅注解放行 | ⚠️ 手工注册工具 | ✅ opt-in | ❌ 自动转换 | ⚠️ 路由级 |
| tools/list 按调用者权限过滤 | ✅ 应用内 RBAC | ❌ | ❌ 无应用内 RBAC | ❌ | ⚠️ 仅边缘层 |
| 复用应用内 RBAC + 数据权限 | ✅ SPI | ❌ 自己做 | ❌ | ❌ | ❌（只有边缘认证） |
| 写操作人工确认 | ✅ 双人确认（批准人≠请求人、双权限） | ❌ | ⚠️ mutating 默认需人工批准，但可自批 | ❌ | ❌ |
| 审计日志 | ✅ 每次 `tools/call` 结局，SPI | ❌ | ✅ 结构化脱敏审计 | ❌ | ⚠️ 网关日志 |

对比基于 2026-12-25 的公开文档与调研，如有出入欢迎提 issue 更正。

## 快速开始

> ⚠️ **尚未发布到 Maven Central。** 下面的坐标目前从 Central 拉不到。
> 请先把 starter 装进本地仓库（或从 [Releases](https://github.com/sssjack/spring-mcp-guard/releases)
> 下载 starter jar 后用下方的 `install:install-file` 安装）。发布到 Central 在路线图上。

```bash
git clone https://github.com/sssjack/spring-mcp-guard.git && cd spring-mcp-guard && mvn install -DskipTests
```

然后在你的应用里引入 starter。你的应用需要已有 `spring-boot-starter-web`
（starter 会传递引入 Spring MVC/Jackson，但不带内嵌 Servlet 容器）：

```xml
<dependency>
  <groupId>io.github.sssjack</groupId>
  <artifactId>spring-mcp-guard-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

```groovy
// Gradle（同样需要先本地 install，或发布到你的内部仓库）
implementation 'io.github.sssjack:spring-mcp-guard-spring-boot-starter:0.2.0'
```

不编译源码、直接安装下载的 Release jar：

```bash
mvn install:install-file -Dfile=spring-mcp-guard-spring-boot-starter-0.2.0.jar \
  -DgroupId=io.github.sssjack -DartifactId=spring-mcp-guard-spring-boot-starter \
  -Dversion=0.2.0 -Dpackaging=jar
```

已验证的 JDK 范围：CI 在 **JDK 8 与 JDK 17** 上构建并跑测试（字节码目标 1.8，
Spring Boot 2.7.18）。其他 JDK 预期可用，但未经 CI 验证。

你的应用编译需带 `-parameters` 保留参数名，工具 schema 才能生成
（本项目父 POM 已配置；你自己的项目也要加）：

```xml
<!-- Maven，你自己项目的 pom.xml -->
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-compiler-plugin</artifactId>
  <configuration><parameters>true</parameters></configuration>
</plugin>
```

```groovy
// Gradle，你自己项目的 build.gradle
tasks.withType(JavaCompile).configureEach { options.compilerArgs << '-parameters' }
```

只标注允许 agent 调用的方法。`@RestController`/`@Controller` **和 `@Service` Bean**
上的方法都可以标注；用 `@McpParam` 描述参数或标 `required = false`
（参数默认必填且非 null；`Optional<T>` 永远可选）：

```java
import io.github.sssjack.mcpguard.annotation.McpExposed;
import io.github.sssjack.mcpguard.annotation.McpParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class OrderController {

    @McpExposed(description = "查询某部门订单",
                readOnly = true, permission = "order:read")
    public List<Order> queryOrders(
            @McpParam(description = "部门名称，如 sales") String department) {
        /* 原有逻辑 */
    }

    @McpExposed(description = "退款一笔订单",
                readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) { /* 原有逻辑 */ }

    // 没标注 -> 对 MCP 客户端永远不可见
    public String internalAdminStats() { /* ... */ }
}
```

### 接入身份（必须做——默认全部拒绝）

开箱状态下所有调用者都是匿名、全部被拒。二选一：

**(a) 仅本地试用：** 信任身份请求头。

```properties
# ⚠️ 仅限本地 demo。任何能访问到应用的人都能伪造这两个头，冒充任意用户、
# 任意权限。共享/生产部署绝不要开，除非前面有可信网关在认证后剥离并重设它们。
spring.mcp.guard.trust-headers=true
```

调用方带 `X-Mcp-Principal: alice` 与 `X-Mcp-Permissions: order:read,order:refund`。

**(b) 生产：** 注册一个基于你现有登录的 `McpPrincipalResolver` Bean。下面示例读
Spring Security 的 `SecurityContext`；基于 session 的写法改为从
`request.getSession()` 取用户 id 与权限。可编译验证的 Sa-Token 版与
Spring Security 版在 [`examples/identity-examples`](examples/identity-examples)。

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

完成。`POST /mcp` 即提供 MCP JSON-RPC。

### curl 试一下（对 demo，请求头信任模式）

> Windows 说明：PowerShell 里 `curl` 是 `Invoke-WebRequest` 的别名，下面的引号写法
> 不能直接用。请用 `curl.exe`（Windows 10+ 自带）或 Git Bash。

1. `tools/list`——只列 alice 有权限的工具：

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read,order:refund' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

预期输出（节选）：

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

2. `tools/call` 调写工具——**不会立即执行**，返回 `confirmationId`：

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read,order:refund' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call",
       "params":{"name":"refundOrder","arguments":{"orderId":1001}}}'
```

预期输出：

```json
{"jsonrpc":"2.0","id":2,"result":{
  "content":[{"type":"text",
    "text":"Write operation requires human confirmation. confirmationId=<id>"}],
  "isError":false,"confirmationId":"<id>","status":"pending"}}
```

3. 由**另一个人**批准。批准人必须**同时**持有 `mcp:confirm` 与工具自身权限
（这里是 `order:refund`）；alice 批自己的单会被拒：

```bash
curl -X POST localhost:8080/mcp/confirmations/<id>/approve \
  -H 'Content-Type: application/json' -d '{}' \
  -H 'X-Mcp-Principal: bob' -H 'X-Mcp-Permissions: mcp:confirm,order:refund'
```

预期输出：

```json
{"content":[{"type":"text","text":"Order 1001 refunded"}],"isError":false}
```

## 配置项

全部配置在 `spring.mcp.guard` 前缀下（starter jar 内含 IDE 补全元数据）：

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `spring.mcp.guard.enabled` | `true` | 总开关；`false` 时不注册任何 MCP 端点、不扫描工具。 |
| `spring.mcp.guard.trust-headers` | `false` | 信任 `X-Mcp-Principal`/`X-Mcp-Permissions` 请求头。仅 demo/可信网关后，见上方警告。 |
| `spring.mcp.guard.max-body-bytes` | `262144`（256 KB） | `POST /mcp` 请求体上限，超限在分发前拒绝。 |
| `spring.mcp.guard.max-arguments-bytes` | `65536`（64 KB） | `tools/call` 的 arguments 对象大小上限。 |
| `spring.mcp.guard.max-result-bytes` | `262144`（256 KB） | 返回给客户端的工具结果大小上限。只是限大小，**不脱敏**。 |
| `spring.mcp.guard.rate-limit-per-minute` | `300` | 每主体每分钟 `tools/call` 上限；`0` 表示关闭限流。 |
| `spring.mcp.guard.disabled-tools` | *（空）* | 逗号分隔的工具名，运行时禁用：`tools/list` 不列、`tools/call` 拒绝。不用改注解的应急开关。 |

## 端点

| 端点 | 谁能调 | 用途 |
|---|---|---|
| `POST /mcp` | 已认证主体 | MCP JSON-RPC：`initialize` / `ping` / `tools/list`（按调用者权限过滤）/ `tools/call`（按工具权限校验；写工具返回 `confirmationId`）。 |
| `GET /mcp/confirmations` | `mcp:confirm` | 待批准的写调用列表。 |
| `GET /mcp/confirmations/{id}` | `mcp:confirm` **且**工具自身权限 | 待确认详情（工具、请求人、参数），供批准人核对。 |
| `POST /mcp/confirmations/{id}/approve` | `mcp:confirm` **且**工具自身权限，批准人≠请求人 | 执行待确认的写调用。 |
| `POST /mcp/confirmations/{id}/reject` | `mcp:confirm` **且**工具自身权限，批准人≠请求人 | 丢弃待确认的写调用。 |
| `GET /mcp/audit` | `mcp:confirm` | 查询近期审计事件（范围见下）。 |

待确认 10 分钟过期。默认确认存储是内存版；生产/多实例请换 DB 版
`McpConfirmationService` Bean。

## 安全模型

```mermaid
flowchart LR
  A[AI agent] -->|POST /mcp| G[spring-mcp-guard]
  G -->|tools/list| F[只列有权限的工具]
  G -->|只读调用| R[RBAC 校验] --> M[你的方法]
  G -->|写调用| P[待人工确认] -->|第二人批准| M
  G --> L[审计: 放行/拒绝/待确认/已执行/已驳回/错误]
```

- **权限 SPI**：替换 `McpPermissionChecker` Bean 即可复用 Sa-Token / Shiro /
  Spring Security / RuoYi 数据权限。默认拒绝匿名、要求工具声明的权限。
  `@McpExposed` 务必声明 `permission`；留空即拒绝（fail-closed）。
- **身份 SPI**：把 `McpPrincipalResolver` 换成你的登录会话（见快速开始）。
  请求头信任默认关闭。
- **双人确认**：写调用只有在批准人（1）不是请求人本人、且（2）**同时**持有
  `mcp:confirm` 与工具自身权限时才执行。只持有其中一个不够，
  详情/批准/驳回三者同理。
- **请求人权限快照**：待确认调用存的是请求时刻的请求人权限，批准时按快照复检。
  如果权限可能在待确认期间被回收、且你要求回收立即生效，请提供
  `McpPrincipalDirectory` Bean，批准时改为按当前权限复检；账号已删除/停用时
  返回一个无权限的主体（而不是 `Optional.empty()`，空表示「查不到、回退快照」）。
- **执行上下文——业务代码依赖「当前用户」前必读。** 确认后的写调用是在
  *批准人*的 HTTP 请求线程里执行的，所以 Spring Security 的 `SecurityContext`、
  Sa-Token 登录上下文、session 属性等 ThreadLocal 状态反映的是批准人
  （只读调用若没走你的 Web 登录，则可能根本没有），**不是原请求人**。
  业务方法若读这类状态，请实现 `McpExecutionContext` SPI：
  `before(principal, tool)` 传入的是*请求人*主体（确认后的写调用也一样），
  在里面按请求人重建登录/租户/数据权限上下文，`after()`（永远在 `finally`
  里调用）负责清理。数据权限/归属校验要写在这个主体上，
  不要写在 Web 框架以为的当前用户上。
- **mass assignment / 返回值卫生**：工具参数会绑定到你的方法参数/DTO 字段上，
  agent 能设置你暴露的任何字段：用窄的入参 DTO、在方法内校验归属与数据权限、
  不要直接绑 JPA 实体。反过来，返回值用脱敏后的 DTO；
  `max-result-bytes` 只限大小，不做任何脱敏。
- **审计范围**：审计记录每次 `tools/call` 的结局
  （放行/拒绝/待确认/确认后执行/已驳回/错误），可经 `GET /mcp/audit` 查询。
  它不是通用 HTTP 访问日志：`initialize`/`ping`/`tools/list` 与确认浏览不在范围内。
  默认经 `McpAuditLogger` SPI 写应用日志，可换 DB/ELK。
- 一键关闭：`spring.mcp.guard.enabled=false`。

## Sa-Token / RuoYi 式权限码对接

如果你的系统已经是 Sa-Token + RuoYi 式权限码（`system:user:list`、
`order:refund` 这类），不需要任何翻译层：`@McpExposed(permission = "...")`
直接写同样的码，resolver 把同样的码返回即可。具体对接方式：

1. **token 怎么传**：MCP 客户端和你的 Web 前端一样，在
   `sa-token.token-name` 配置的请求头（默认 `satoken`）里带 token 值，
   如 `satoken: <token值>`。Sa-Token 自己的过滤器/拦截器（由
   sa-token-spring-boot-starter 注册，和你现有应用里一样）绑定请求上下文，
   `StpUtil` 才能解析出登录 id 与权限列表。此模式下不要开
   `spring.mcp.guard.trust-headers`（保持默认 `false`），`X-Mcp-*` 头不被信任。
2. **权限码怎么来**：`StpUtil.getPermissionList()` 返回你实现的
   `StpInterface#getPermissionList` 的结果——RuoYi 式系统里就是菜单表里那套
   `模块:资源:操作` 码。resolver 把它原样装进 `McpPrincipal`。
3. **批准人权限怎么配**：在你的 RBAC 菜单/权限表里新增一个权限码
   `mcp:confirm`，授给能批准的人；同时批准人还必须有被批工具自身的权限码，
   两个缺一不可，且不能批自己发起的调用。
4. **数据权限注意**：RuoYi 的数据权限（`@DataScope` 等）通常依赖
   ThreadLocal 里的当前登录用户。确认后的写调用在批准人线程执行，
   `StpUtil` 反映的是批准人——请实现 `McpExecutionContext.before(...)`，
   按传入的请求人主体重建 Sa-Token 登录上下文（或把数据权限校验改写为
   显式传请求人 id），否则数据范围会按批准人算，这是越权风险。

可编译验证的示例在 [`examples/identity-examples`](examples/identity-examples)
（`cn.dev33:sa-token-spring-boot-starter:1.46.0`，Java 8 字节码，对应 Boot 2.7.18；
该模块只做编译验证，不进 demo 打包，两个示例二选一注册为 Bean）。

## 运行 demo

每个 [GitHub Release](https://github.com/sssjack/spring-mcp-guard/releases) 包含：

- `spring-mcp-guard-demo-0.2.0.jar`——可运行 demo（JDK 8+）：
  [直达下载](https://github.com/sssjack/spring-mcp-guard/releases/download/v0.2.0/spring-mcp-guard-demo-0.2.0.jar)
- `spring-mcp-guard-spring-boot-starter-0.2.0.jar`——starter，供 `install:install-file`
- `spring-mcp-guard-0.2.0.zip`——两个 jar + `run-demo.sh` / `run-demo.bat` + 三语 README + LICENSE
- `spring-mcp-guard-0.2.0.sha256`——校验和

```bash
# 解压后（脚本按自身位置找 jar、检查 java、打印访问地址）：
./run-demo.sh        # macOS / Linux
run-demo.bat         # Windows（双击也可以）
# 或直接运行，任意系统：
java -jar spring-mcp-guard-demo-0.2.0.jar
```

打开 http://localhost:8080 —— 响应式页面，iOS Safari / 安卓浏览器经局域网
（`http://<电脑IP>:8080`）也能访问。若启动报 8080 端口已被占用，
关掉占用进程或加 `--server.port=8081` 换端口。本项目没有 iOS/Windows 原生 App，
demo 与官网均为 Web 形态。也可源码构建：`mvn package` 后运行
`examples/demo/target/*.jar`。

## 兼容性说明

- 字节码目标 Java 8；在 Spring Boot 2.7.18 上开发并测试，CI 验证 JDK 8 与 17。
- Boot 3：已包含自动装配注册（`AutoConfiguration.imports`），但 Servlet API 已从 `javax.*`
  迁到 `jakarta.*`，两个 Web 类需改 import。独立的 Boot 3 模块在路线图上——尚未验证，不要假设开箱可用。
- 仅协议子集：暂无 resources/prompts/sampling；Streamable HTTP 会话语义做了简化（无状态 POST）。
  SSE/stdio 传输在路线图上。

## 路线图

- [ ] Spring Boot 3 / jakarta 模块（真验证）
- [ ] DB 版确认与审计实现
- [x] Sa-Token / Spring Security 身份解析示例（`examples/identity-examples`）
- [ ] SSE 传输、resources 与 prompts
- [ ] 发布到 Maven Central（待维护者账号开通）

## 许可证

[MIT](LICENSE)
