package io.github.sssjack.mcpguard.core;

import java.time.Instant;

/**
 * One audit record. String fields are sanitised on construction (control
 * characters stripped, length capped) so a hostile principal id / tool name /
 * detail cannot forge extra log lines (log injection).
 */
public final class McpAuditEvent {
    public enum Outcome {
        ALLOWED, DENIED, PENDING_CONFIRMATION, APPROVED, CONFIRMED_EXECUTED, REJECTED, ERROR, RATE_LIMITED
    }
    private final long timestampMillis;
    private final String principalId;
    private final String toolName;
    private final boolean readOnly;
    private final Outcome outcome;
    private final String detail;

    public McpAuditEvent(String principalId, String toolName, boolean readOnly, Outcome outcome, String detail) {
        this.timestampMillis = System.currentTimeMillis();
        this.principalId = clean(principalId, 128);
        this.toolName = clean(toolName, 128);
        this.readOnly = readOnly;
        this.outcome = outcome;
        this.detail = clean(detail, 512);
    }
    public long getTimestampMillis() { return timestampMillis; }
    public String getPrincipalId() { return principalId; }
    public String getToolName() { return toolName; }
    public boolean isReadOnly() { return readOnly; }
    public Outcome getOutcome() { return outcome; }
    public String getDetail() { return detail; }

    /** Structured key=value rendering with quoted values and an ISO-8601 timestamp. */
    @Override public String toString() {
        return "ts=\"" + Instant.ofEpochMilli(timestampMillis).toString() + "\""
                + " principal=" + quoted(principalId)
                + " tool=" + quoted(toolName)
                + " readOnly=" + readOnly
                + " outcome=" + outcome
                + " detail=" + quoted(detail);
    }
    static String clean(String value, int maxLength) {
        if (value == null) return null;
        StringBuilder sb = new StringBuilder(Math.min(value.length(), maxLength));
        for (int i = 0; i < value.length() && sb.length() < maxLength; i++) {
            char c = value.charAt(i);
            sb.append(c < 0x20 || c == 0x7f ? ' ' : c);
        }
        return sb.toString();
    }
    private static String quoted(String value) {
        if (value == null) return "\"\"";
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
