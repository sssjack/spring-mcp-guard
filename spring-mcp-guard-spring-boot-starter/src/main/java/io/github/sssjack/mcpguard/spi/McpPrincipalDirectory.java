package io.github.sssjack.mcpguard.spi;

import io.github.sssjack.mcpguard.core.McpPrincipal;

import java.util.Optional;

/**
 * Looks up a principal's <em>current</em> permissions by id.
 *
 * <p><b>Snapshot semantics:</b> when a write call is parked for confirmation, the
 * requester's principal (id + permissions at request time) is stored with it.
 * By default that snapshot is what gets re-checked at approval time, so a
 * permission revoked between request and approval would still pass until the
 * pending call expires (default TTL 10 minutes). If you implement this SPI
 * (backed by your user/role store), the dispatcher instead re-checks the
 * requester using the principal returned here — i.e. current permissions —
 * and also passes that current principal to
 * {@link McpExecutionContext#before}. Returning {@link Optional#empty()}
 * means "no current record available" and falls back to the stored snapshot;
 * note that this also means a deleted/disabled account is not distinguished
 * from "directory not implemented", so return a principal with no permissions
 * (rather than empty) for accounts that no longer exist if you want them denied.</p>
 */
public interface McpPrincipalDirectory {
    default Optional<McpPrincipal> findById(String principalId) { return Optional.empty(); }
}
