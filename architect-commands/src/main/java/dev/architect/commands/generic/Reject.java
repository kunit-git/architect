package dev.architect.commands.generic;

import dev.architect.commands.CommandException;
import dev.architect.model.Diagnostic;
import java.util.UUID;

/** Rejection codes of the generic commands, in addition to the validator's codes. */
final class Reject {
  static final String NOT_FOUND = "NOT_FOUND";
  static final String LIBRARY_READ_ONLY = "LIBRARY_READ_ONLY";
  static final String LIBRARY_RESIDENT = "LIBRARY_RESIDENT";
  static final String FOREIGN_READ_ONLY = "FOREIGN_READ_ONLY";
  static final String DUPLICATE_ID = "DUPLICATE_ID";
  static final String UNKNOWN_STEREOTYPE = "UNKNOWN_STEREOTYPE";
  static final String ABSTRACT_STEREOTYPE = "ABSTRACT_STEREOTYPE";
  static final String UNKNOWN_PROPERTY = "UNKNOWN_PROPERTY";
  static final String INVALID_VALUE = "INVALID_VALUE";
  static final String ROOT_IMMUTABLE = "ROOT_IMMUTABLE";
  static final String OWNERSHIP_CYCLE = "OWNERSHIP_CYCLE";
  static final String NOT_A_CONNECTION = "NOT_A_CONNECTION";
  static final String UNKNOWN_ROLE = "UNKNOWN_ROLE";
  static final String ROLE_TARGET = "ROLE_TARGET";
  static final String MISSING_OWNER = "MISSING_OWNER";
  static final String NOT_ORDERED = "NOT_ORDERED";
  static final String INVALID_PLACEMENT = "INVALID_PLACEMENT";
  static final String DELETE_RESTRICTED = "DELETE_RESTRICTED";
  static final String UNKNOWN_DIAGRAM_TYPE = "UNKNOWN_DIAGRAM_TYPE";
  static final String UNKNOWN_RECIPE = "UNKNOWN_RECIPE";
  static final String NO_PRESENTATION = "NO_PRESENTATION";
  static final String EDGE_ENDPOINT_MISSING = "EDGE_ENDPOINT_MISSING";
  static final String PROFILE_CHANGE_UNSUPPORTED = "PROFILE_CHANGE_UNSUPPORTED";
  static final String PROFILE_IN_USE = "PROFILE_IN_USE";
  static final String NOT_GRAPHICAL = "NOT_GRAPHICAL";
  static final String NOT_A_VIEW = "NOT_A_VIEW";

  private Reject() {}

  static CommandException of(String code, String message, UUID... ids) {
    return new CommandException(Diagnostic.error(code, null, message, ids));
  }
}
