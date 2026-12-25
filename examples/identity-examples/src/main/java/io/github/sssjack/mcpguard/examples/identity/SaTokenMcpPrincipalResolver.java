package io.github.sssjack.mcpguard.examples.identity;

import cn.dev33.satoken.stp.StpUtil;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;

import javax.servlet.http.HttpServletRequest;
import java.util.HashSet;

/**
 * Sa-Token backed {@link McpPrincipalResolver} (RuoYi-style permission codes).
 *
 * <p>How the token reaches this code: the MCP client sends the Sa-Token token
 * exactly as your web frontend does, in the header named by
 * {@code sa-token.token-name} (default {@code satoken}), e.g.
 * {@code satoken: <token-value>}. Sa-Token's own filter/interceptor (registered
 * by sa-token-spring-boot-starter, same as in your existing app) binds the
 * request context, so {@link StpUtil} can resolve the login id and the
 * permission list from it. No {@code X-Mcp-*} headers are trusted in this mode;
 * keep {@code spring.mcp.guard.trust-headers=false} (the default).
 *
 * <p>Permission codes: {@link StpUtil#getPermissionList()} returns whatever
 * your {@code StpInterface#getPermissionList} implementation returns — in a
 * RuoYi-style system that is the familiar {@code module:resource:action} codes
 * (e.g. {@code system:user:list}). Declare the same codes in
 * {@code @McpExposed(permission = "...")}, and grant approvers both
 * {@code mcp:confirm} and the tool's own permission.
 *
 * <p>Register exactly ONE resolver bean in your app (this one OR the Spring
 * Security one), e.g. annotate with {@code @Component} or declare a
 * {@code @Bean}. This example class is intentionally not annotated so both
 * examples can live in one compile-checked module.
 */
public class SaTokenMcpPrincipalResolver implements McpPrincipalResolver {

    @Override
    public McpPrincipal resolve(HttpServletRequest request) {
        if (!StpUtil.isLogin()) {
            return McpPrincipal.anonymous();
        }
        return new McpPrincipal(
                StpUtil.getLoginIdAsString(),
                new HashSet<String>(StpUtil.getPermissionList()));
    }
}
