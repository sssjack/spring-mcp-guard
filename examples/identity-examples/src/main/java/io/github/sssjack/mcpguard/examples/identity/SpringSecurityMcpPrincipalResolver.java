package io.github.sssjack.mcpguard.examples.identity;

import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.Set;

/**
 * Spring Security backed {@link McpPrincipalResolver}.
 *
 * <p>Reads the {@link Authentication} your existing security filter chain
 * already put into the {@code SecurityContext} (session cookie, bearer token,
 * whatever you use today) and maps its granted authorities to MCP permission
 * codes. Declare the same codes in {@code @McpExposed(permission = "...")};
 * if your authorities are role names ({@code ROLE_ADMIN}), either grant
 * fine-grained authorities such as {@code order:refund} and {@code mcp:confirm}
 * or translate roles to permission codes here.
 *
 * <p>Register exactly ONE resolver bean in your app (this one OR the Sa-Token
 * one), e.g. annotate with {@code @Component} or declare a {@code @Bean}.
 * This example class is intentionally not annotated so both examples can live
 * in one compile-checked module.
 */
public class SpringSecurityMcpPrincipalResolver implements McpPrincipalResolver {

    @Override
    public McpPrincipal resolve(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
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
