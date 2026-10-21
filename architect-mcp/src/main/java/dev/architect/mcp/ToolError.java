package dev.architect.mcp;

import java.util.*;

/**
 * A tool call failed with a stable code. It becomes a tool result with {@code isError: true} and a
 * structured {@code error} object; the model is unchanged unless the code says otherwise.
 *
 * <p>Codes: {@code INVALID_ARGUMENT}, {@code ACCESS_DENIED}, {@code NOT_FOUND}, {@code
 * REVISION_CHANGED} (a cursor's or requested revision is no longer available), {@code
 * STALE_REVISION}, {@code SESSION_MISMATCH}, {@code PREVIEW_REQUIRED}, {@code PREVIEW_MISMATCH},
 * {@code IDEMPOTENCY_CONFLICT}, {@code IN_PROGRESS}, {@code REJECTED} (the command engine refused
 * the change set; see {@code problems}), {@code UNDO_UNAVAILABLE}, {@code UNDO_CONFLICT}, {@code
 * EXTERNAL_CHANGE}, {@code RECOVERY_REQUIRED}, {@code SAVE_FAILED}, {@code SESSION_CLOSED}, {@code
 * MODEL_UNREADABLE}, {@code SNAPSHOT_UNAVAILABLE}.
 */
public final class ToolError extends RuntimeException {
  private final String code;
  private final Map<String, Object> details;

  public ToolError(String code, String message) {
    this(code, message, Map.of());
  }

  public ToolError(String code, String message, Map<String, ?> details) {
    super(message);
    this.code = Objects.requireNonNull(code);
    this.details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
  }

  public String code() {
    return code;
  }

  public Map<String, Object> details() {
    return details;
  }

  static ToolError invalid(String message) {
    return new ToolError("INVALID_ARGUMENT", message);
  }

  /** The structured error object of a tool result. */
  Map<String, Object> toJson() {
    var out = new LinkedHashMap<String, Object>();
    out.put("code", code);
    out.put("message", getMessage());
    out.putAll(details);
    return out;
  }
}
