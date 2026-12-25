package io.github.sssjack.mcpguard.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.sssjack.mcpguard.core.McpDispatcher;
import io.github.sssjack.mcpguard.core.McpToolInvoker;
import io.github.sssjack.mcpguard.core.McpToolScanner;
import io.github.sssjack.mcpguard.spi.*;
import io.github.sssjack.mcpguard.web.McpGuardController;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(prefix = "spring.mcp.guard", name = "enabled", havingValue = "true", matchIfMissing = true)
public class McpGuardAutoConfiguration {

    @Bean @ConditionalOnMissingBean
    public McpToolScanner mcpToolScanner() { return new McpToolScanner(); }

    @Bean @ConditionalOnMissingBean
    public McpPermissionChecker mcpPermissionChecker() { return new DefaultMcpPermissionChecker(); }

    @Bean @ConditionalOnMissingBean
    public McpConfirmationService mcpConfirmationService() { return new InMemoryMcpConfirmationService(); }

    @Bean @ConditionalOnMissingBean
    public McpAuditLogger mcpAuditLogger() { return new LoggingMcpAuditLogger(); }

    /**
     * Fail-closed default: without an explicit resolver bean (your login session)
     * or spring.mcp.guard.trust-headers=true (trusted gateway sets headers after auth),
     * every caller is anonymous and therefore denied.
     */
    @Bean @ConditionalOnMissingBean
    public McpPrincipalResolver mcpPrincipalResolver(
            @org.springframework.beans.factory.annotation.Value("${spring.mcp.guard.trust-headers:false}") boolean trustHeaders) {
        if (trustHeaders) {
            org.apache.commons.logging.LogFactory.getLog(McpGuardAutoConfiguration.class)
                    .warn("spring.mcp.guard.trust-headers=true: trusting X-Mcp-* headers. "
                            + "Only safe behind a gateway that sets them after authentication.");
            return new HeaderMcpPrincipalResolver();
        }
        return new McpPrincipalResolver() {
            @Override public io.github.sssjack.mcpguard.core.McpPrincipal resolve(javax.servlet.http.HttpServletRequest request) {
                return io.github.sssjack.mcpguard.core.McpPrincipal.anonymous();
            }
        };
    }

    @Bean @ConditionalOnMissingBean
    public McpDispatcher mcpDispatcher(McpToolScanner scanner, McpPermissionChecker checker,
                                       McpConfirmationService confirmation, McpAuditLogger audit, ObjectMapper mapper) {
        return new McpDispatcher(scanner, new McpToolInvoker(mapper), checker, confirmation, audit, mapper);
    }

    @Bean @ConditionalOnMissingBean
    public McpGuardController mcpGuardController(McpDispatcher dispatcher, McpPrincipalResolver resolver) {
        return new McpGuardController(dispatcher, resolver);
    }
}
