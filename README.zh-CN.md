# 🛡️ spring-mcp-guard

**为存量 Spring Boot 2.7 (Boot 3 on roadmap) 系统提供「默认拒绝」的 MCP 安全暴露。**

[English](README.md) · [日本語](README.ja.md) · [官网](https://sssjack.github.io/spring-mcp-guard/)

![架构图](docs/assets/architecture.svg)

你的内部系统已经有 Controller、登录和 RBAC，AI agent 想通过 MCP 调用它们。
危险的捷径是把**所有**端点一键暴露、事后再补认证。
spring-mcp-guard 把默认值翻过来：**不标注就不暴露**，只读/写工具分开，
复用你现有的权限，写操作等人工确认，每次调用全量审计。

## 为什么做

- Spring AI 的 MCP starter 默认无认证，安全要应用自己做。
- springdoc 的 MCP 集成早期默认暴露全部端点（后改为 opt-in），且当前版本线只对应
  Spring Boot 4，存量 Boot 2.7 系统走不了。
- 官方 MCP Java SDK（`io.modelcontextprotocol.sdk:mcp`，2026-12-25 核查为 2.2.1）要求
  Java 17+，Java 8 / Boot 2.7 存量系统被排除。本项目因此直接实现 MCP 协议子集
  （`initialize` / `ping` / `tools/list` / `tools/call`，JSON-RPC 2.0 over HTTP），
  零 SDK 依赖、Java 8 字节码。

## 与竞品对比

| 能力 | spring-mcp-guard | Spring AI MCP starter | springdoc MCP | api2mcp4j | Kong / Cloudflare MCP 网关 |
|---|---|---|---|---|---|
| Spring Boot 2.7 / Java 8 存量 | ✅ | ❌（Boot 3+/Java 17） | ❌（Boot 4 线） | ⚠️ 部分 | 不适用（网关层） |
| 默认拒绝白名单 | ✅ 仅注解放行 | ⚠️ 手工注册工具 | ⚠️ 新版 opt-in | ❌ 自动转换 | ⚠️ 路由级 |
| 复用应用内 RBAC + 数据权限 | ✅ SPI | ❌ 自己做 | ❌ | ❌ | ❌（只有边缘认证） |
| 写操作人工确认 | ✅ 内置 | ❌ | ❌ | ❌ | ❌ |
| 每次调用全量审计 | ✅ 内置 SPI | ❌ | ⚠️（曾有凭据未脱敏问题） | ❌ | ⚠️ 网关日志 |
| tools/list 按调用者权限过滤 | ✅ | ❌ | ❌ | ❌ | ⚠️ |

对比基于 2026-12-25 的公开文档与调研，如有出入欢迎提 issue 更正。

## 快速开始

引入 starter（源码构建，或从 [Releases](https://github.com/sssjack/spring-mcp-guard/releases) 下载 jar）：

```xml
<dependency>
  <groupId>io.github.sssjack</groupId>
  <artifactId>spring-mcp-guard-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

尚未发布到 Maven Central：先运行一次 `mvn install -DskipTests` 把 starter 装进本地仓库，依赖才能解析。

只标注允许 agent 调用的方法：

```java
@RestController
public class OrderController {

    @McpExposed(description = "查询某部门订单",
                readOnly = true, permission = "order:read")
    public List<Order> queryOrders(String department) { /* 原有逻辑 */ }

    @McpExposed(description = "退款一笔订单",
                readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) { /* 原有逻辑 */ }

    // 没标注 -> 对 MCP 客户端永远不可见
    public String internalAdminStats() { /* ... */ }
}
```

完成。`POST /mcp` 即提供 MCP JSON-RPC。编译需带 `-parameters` 保留参数名（父 POM 已配置）。

## 安全模型

```mermaid
flowchart LR
  A[AI agent] -->|POST /mcp| G[spring-mcp-guard]
  G -->|tools/list| F[只列有权限的工具]
  G -->|只读调用| R[RBAC 校验] --> M[你的方法]
  G -->|写调用| P[待人工确认] -->|人工批准| M
  G --> L[审计日志: 放行/拒绝/待确认/已执行/错误]
```

- **权限 SPI**：替换 `McpPermissionChecker` Bean 即可复用 Sa-Token / Shiro / Spring Security /
  RuoYi 数据权限。默认实现拒绝匿名、要求工具声明的权限。
- **身份 SPI**：把 `McpPrincipalResolver` 换成你的登录会话。默认的请求头解析
  （`X-Mcp-Principal`、`X-Mcp-Permissions`）仅用于演示/可信网关之后。
- **确认 SPI**：写调用返回 `confirmationId`，只有持有 `mcp:confirm` 权限的人调用
  `POST /mcp/confirmations/{id}/approve` 后才执行。默认内存存储，生产请换 DB 实现。
- **审计 SPI**：每次结果（放行/拒绝/待确认/确认后执行/已驳回/错误）都记录。
  默认写应用日志，可换 DB/ELK。
- 一键关闭：`spring.mcp.guard.enabled=false。
- 请求头信任**默认关闭**（所有调用者匿名=拒绝）。只有在网关认证后设置请求头时才开 `spring.mcp.guard.trust-headers=true`——demo 这样做了，生产不要直接暴露。批准人必须与请求人不同；待确认 10 分钟过期。`。

## 运行 demo

```bash
# macOS / Linux / Windows（PowerShell 或 cmd）通用，需 JDK 8+
java -jar spring-mcp-guard-demo-0.1.0.jar
```

打开 http://localhost:8080 —— 响应式页面，iOS Safari / 安卓浏览器经局域网
（`http://<电脑IP>:8080`）也能访问。本项目没有 iOS/Windows 原生 App，demo 与官网均为 Web 形态。
也可源码构建：`mvn package` 后运行 `examples/demo/target/*.jar`。

curl 试一下：

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

## 兼容性说明

- 字节码目标 Java 8；在 Spring Boot 2.7.18 上开发并测试通过。
- Boot 3：已包含自动装配注册（`AutoConfiguration.imports`），但 Servlet API 已从 `javax.*`
  迁到 `jakarta.*`，两个 Web 类需改 import。独立的 Boot 3 模块在路线图上——尚未验证，不要假设开箱可用。
- 仅协议子集：暂无 resources/prompts/sampling；Streamable HTTP 会话语义做了简化（无状态 POST）。
  SSE/stdio 传输在路线图上。

## 路线图

- [ ] Spring Boot 3 / jakarta 模块（真验证）
- [ ] DB 版确认与审计实现
- [ ] Sa-Token / Spring Security 身份解析示例
- [ ] SSE 传输、resources 与 prompts
- [ ] 发布到 Maven Central

## 许可证

[MIT](LICENSE)
