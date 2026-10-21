package dev.architect.mcp;

import java.util.*;

/**
 * Bounded idempotency receipts of mutations, kept in local memory for one model session. A retry
 * with the same client, key and request returns the recorded outcome instead of applying the edit
 * twice; the same key with a different request is refused. Receipts do not survive a restart, and
 * the oldest are dropped beyond the capacity: {@code get_operation_status} then reports {@code
 * unknown}, and the agent must re-read the model rather than replay blindly.
 */
final class Receipts {
  enum Status {
    IN_PROGRESS("in_progress"),
    APPLIED("applied"),
    SAVED("saved"),
    UNDONE("undone"),
    REJECTED("rejected"),
    FAILED("failed");

    final String id;

    Status(String id) {
      this.id = id;
    }

    /** Rejected and failed requests changed nothing, so their key may be retried. */
    boolean retryable() {
      return this == REJECTED || this == FAILED;
    }
  }

  static final class Receipt {
    final UUID operationId = UUID.randomUUID();
    final String clientId;
    final String key;
    final String tool;
    final String fingerprint;
    volatile Status status = Status.IN_PROGRESS;
    volatile UUID transactionId;
    volatile Map<String, Object> result = Map.of();
    volatile boolean fresh = true;

    Receipt(String clientId, String key, String tool, String fingerprint) {
      this.clientId = clientId;
      this.key = key;
      this.tool = tool;
      this.fingerprint = fingerprint;
    }

    Map<String, Object> toJson() {
      var out = new LinkedHashMap<String, Object>();
      out.put("operationId", operationId.toString());
      out.put("idempotencyKey", key);
      out.put("tool", tool);
      out.put("status", status.id);
      if (transactionId != null) out.put("transactionId", transactionId.toString());
      return out;
    }
  }

  private final int capacity;
  private final LinkedHashMap<List<String>, Receipt> byKey = new LinkedHashMap<>();
  private final Map<UUID, Receipt> byOperation = new HashMap<>();

  Receipts(int capacity) {
    this.capacity = capacity;
  }

  /**
   * Starts a mutation, or finds the earlier one with the same key. The returned receipt is {@code
   * fresh} when the caller must perform the mutation.
   */
  synchronized Receipt begin(String clientId, String key, String tool, String fingerprint) {
    var k = List.of(clientId, key);
    var existing = byKey.get(k);
    if (existing != null && !existing.status.retryable()) {
      if (!existing.tool.equals(tool) || !existing.fingerprint.equals(fingerprint))
        throw new ToolError(
            "IDEMPOTENCY_CONFLICT",
            "Idempotency key '" + key + "' was already used for a different request",
            Map.of("operation", existing.toJson()));
      if (existing.status == Status.IN_PROGRESS)
        throw new ToolError(
            "IN_PROGRESS",
            "The request with this idempotency key is still running; check get_operation_status",
            Map.of("operation", existing.toJson()));
      existing.fresh = false;
      return existing;
    }
    if (existing != null) byOperation.remove(existing.operationId);
    var receipt = new Receipt(clientId, key, tool, fingerprint);
    byKey.remove(k);
    byKey.put(k, receipt);
    byOperation.put(receipt.operationId, receipt);
    while (byKey.size() > capacity) {
      var oldest = byKey.entrySet().iterator();
      var drop = oldest.next().getValue();
      if (drop.status == Status.IN_PROGRESS) break;
      oldest.remove();
      byOperation.remove(drop.operationId);
    }
    return receipt;
  }

  synchronized void complete(
      Receipt receipt, Status status, UUID transactionId, Map<String, Object> result) {
    receipt.status = status;
    receipt.transactionId = transactionId;
    receipt.result = result;
  }

  synchronized Optional<Receipt> byKey(String clientId, String key) {
    return Optional.ofNullable(byKey.get(List.of(clientId, key)));
  }

  synchronized Optional<Receipt> byOperation(UUID operationId) {
    return Optional.ofNullable(byOperation.get(operationId));
  }
}
