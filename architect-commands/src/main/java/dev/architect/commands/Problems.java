package dev.architect.commands;

import dev.architect.model.Diagnostic;
import java.util.UUID;

/** Rejection codes used by commands, in addition to the validator's structural codes. */
final class Problems {
  static final String NOT_FOUND = "NOT_FOUND";
  static final String DUPLICATE_ID = "DUPLICATE_ID";
  static final String INVALID_OWNER_KIND = "INVALID_OWNER_KIND";
  static final String OWNERSHIP_CYCLE = "OWNERSHIP_CYCLE";
  static final String INVALID_REFERENCE_KIND = "INVALID_REFERENCE_KIND";
  static final String UNKNOWN_PROPERTY = "UNKNOWN_PROPERTY";
  static final String INVALID_VALUE = "INVALID_VALUE";
  static final String MISSING_PROPERTY = "MISSING_PROPERTY";
  static final String INVALID_PLACEMENT = "INVALID_PLACEMENT";
  static final String ORDER_KEYS_NEED_REBALANCE = "ORDER_KEYS_NEED_REBALANCE";
  static final String ROOT_IMMUTABLE = "ROOT_IMMUTABLE";
  static final String UNSUPPORTED = "UNSUPPORTED";
  static final String INVALID_VIEW_KIND = "INVALID_VIEW_KIND";
  static final String EDGE_ENDPOINT_MISSING = "EDGE_ENDPOINT_MISSING";
  static final String INVALID_NESTING = "INVALID_NESTING";
  static final String EDGE_ENDPOINT_MISMATCH = "EDGE_ENDPOINT_MISMATCH";

  private Problems() {}

  static CommandException reject(String code, String message, UUID... ids) {
    return new CommandException(Diagnostic.error(code, null, message, ids));
  }
}
