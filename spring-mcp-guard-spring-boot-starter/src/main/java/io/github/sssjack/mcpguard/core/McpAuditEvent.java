package io.github.sssjack.mcpguard.core;

public final class McpAuditEvent {
    public enum Outcome { ALLOWED, DENIED, PENDING_CONFIRMATION, CONFIRMED_EXECUTED, REJECTED, ERROR }
    private final long timestampMillis;
    private final String principalId;
    private final String toolName;
    private final boolean readOnly;
    private final Outcome outcome;
    private final String detail;

    public McpAuditEvent(String principalId, String toolName, boolean readOnly, Outcome outcome, String detail) {
        this.timestampMillis = System.currentTimeMillis();
        this.principalId = principalId; this.toolName = toolName; this.readOnly = readOnly;
        this.outcome = outcome; this.detail = detail;
    }
    public long getTimestampMillis() { return timestampMillis; }
    public String getPrincipalId() { return principalId; }
    public String getToolName() { return toolName; }
    public boolean isReadOnly() { return readOnly; }
    public Outcome getOutcome() { return outcome; }
    public String getDetail() { return detail; }
    @Override public String toString() {
        return "McpAuditEvent{ts=" + timestampMillis + ", principal=" + principalId + ", tool=" + toolName
                + ", readOnly=" + readOnly + ", outcome=" + outcome + ", detail=" + detail + "}";
    }
}
