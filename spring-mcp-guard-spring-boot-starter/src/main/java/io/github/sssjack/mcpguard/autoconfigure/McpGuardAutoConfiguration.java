package io.github.sssjack.mcpguard.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.sssjack.mcpguard.core.McpDispatcher;
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.core.McpToolInvoker;
import io.github.sssjack.mcpguard.core.McpToolScanner;
import io.github.sssjack.mcpguard.spi.DefaultMcpPermissionChecker;
import io.github.sssjack.mcpguard.spi.HeaderMcpPrincipalResolver;
import io.github.sssjack.mcpguard.spi.InMemoryMcpConfirmationService;
import io.github.sssjack.mcpguard.spi.LoggingMcpAuditLogger;
import io.github.sssjack.mcpguard.spi.McpAuditLogger;
import io.github.sssjack.mcpguard.spi.McpConfirmationService;
import io.github.sssjack.mcpguard.spi.McpExecutionContext;
import io.github.sssjack.mcpguard.spi.McpPermissionChecker;
import io.github.sssjack.mcpguard.spi.McpPrincipalDirectory;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;
import io.github.sssjack.mcpguard.web.MaxBodySizeFilter;
import io.github.sssjack.mcpguard.web.McpGuardController;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.servlet.http.HttpServletRequest;

/**
 * Servlet web applications only. Configuration (all under {@code spring.mcp.guard}):
 * {@code enabled} (default true), {@code trust-headers} (default false),
 * {@code max-body-bytes} (256 KB), {@code max-arguments-bytes} (64 KB),
 * {@code max-result-bytes} (256 KB), {@code rate-limit-per-minute} (300, 0 = off),
 * {@code disabled-tools} (comma-separated tool names).
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "spring.mcp.guard", name = "enabled", havingValue = "true", matchIfMissing = true)
public class McpGuardAutoConfiguration {
    private static final Log LOG = LogFactory.getLog(McpGuardAutoConfiguration.class);

    @Bean @ConditionalOnMissingBean
    public McpToolScanner mcpToolScanner() { return new McpToolScanner(); }

    @Bean @ConditionalOnMissingBean
    public McpPermissionChecker mcpPermissionChecker() { return new DefaultMcpPermissionChecker(); }

    @Bean @ConditionalOnMissingBean
    public McpConfirmationService mcpConfirmationService() { return new InMemoryMcpConfirmationService(); }

    @Bean @ConditionalOnMissingBean
    public McpAuditLogger mcpAuditLogger() { return new LoggingMcpAuditLogger(); }

    @Bean @ConditionalOnMissingBean
    public McpExecutionContext mcpExecutionContext() { return new McpExecutionContext() { }; }

    @Bean @ConditionalOnMissingBean
    public McpPrincipalDirectory mcpPrincipalDirectory() { return new McpPrincipalDirectory() { }; }

    /**
     * Fail-closed default: without an explicit resolver bean (your login session)
     * or spring.mcp.guard.trust-headers=true (trusted gateway sets headers after auth),
     * every caller is anonymous and therefore denied.
     */
    @Bean @ConditionalOnMissingBean
    public McpPrincipalResolver mcpPrincipalResolver(
            @Value("${spring.mcp.guard.trust-headers:false}") boolean trustHeaders) {
        if (trustHeaders) {
            LOG.warn("spring.mcp.guard.trust-headers=true: trusting X-Mcp-* headers. "
                    + "Only safe behind a gateway that sets them after authentication.");
            return new HeaderMcpPrincipalResolver();
        }
        LOG.warn("spring-mcp-guard: no McpPrincipalResolver bean and trust-headers is off, so every MCP caller "
                + "is anonymous and will be denied. Provide a resolver backed by your login session, "
                + "or set spring.mcp.guard.trust-headers=true behind a trusted gateway.");
        return new McpPrincipalResolver() {
            @Override public McpPrincipal resolve(HttpServletRequest request) {
                return McpPrincipal.anonymous();
            }
        };
    }

    @Bean @ConditionalOnMissingBean
    public McpDispatcher mcpDispatcher(McpToolScanner scanner, McpPermissionChecker checker,
                                       McpConfirmationService confirmation, McpAuditLogger audit,
                                       McpExecutionContext executionContext,
                                       McpPrincipalDirectory principalDirectory,
                                       ObjectMapper mapper,
                                       @Value("${spring.mcp.guard.max-arguments-bytes:65536}") int maxArgumentsBytes,
                                       @Value("${spring.mcp.guard.max-result-bytes:262144}") int maxResultBytes,
                                       @Value("${spring.mcp.guard.rate-limit-per-minute:300}") int rateLimitPerMinute,
                                       @Value("${spring.mcp.guard.disabled-tools:}") String disabledTools) {
        McpDispatcher dispatcher = new McpDispatcher(scanner, new McpToolInvoker(mapper), checker, confirmation, audit, mapper);
        dispatcher.setExecutionContext(executionContext);
        dispatcher.setPrincipalDirectory(principalDirectory);
        dispatcher.setMaxArgumentsBytes(maxArgumentsBytes);
        dispatcher.setMaxResultBytes(maxResultBytes);
        dispatcher.setRateLimitPerMinute(rateLimitPerMinute);
        dispatcher.setDisabledTools(disabledTools);
        return dispatcher;
    }

    @Bean
    @ConditionalOnMissingBean(name = "mcpGuardBodySizeFilter")
    public FilterRegistrationBean<MaxBodySizeFilter> mcpGuardBodySizeFilter(
            @Value("${spring.mcp.guard.max-body-bytes:262144}") long maxBodyBytes) {
        FilterRegistrationBean<MaxBodySizeFilter> registration =
                new FilterRegistrationBean<MaxBodySizeFilter>(new MaxBodySizeFilter(maxBodyBytes));
        registration.addUrlPatterns("/mcp", "/mcp/*");
        registration.setName("mcpGuardBodySizeFilter");
        return registration;
    }

    @Bean @ConditionalOnMissingBean
    public McpGuardController mcpGuardController(McpDispatcher dispatcher, McpPrincipalResolver resolver) {
        LOG.info("spring-mcp-guard: MCP endpoint POST /mcp (confirmations under /mcp/confirmations, "
                + "audit at GET /mcp/audit); identity resolver: " + resolver.getClass().getName());
        return new McpGuardController(dispatcher, resolver);
    }
}
