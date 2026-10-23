package dev.architect.model;

/**
 * The kind of a {@link Message}, as UML's {@code MessageSort} (ADR 0008 §11): a synchronous or
 * asynchronous call, an asynchronous signal, a reply, or a message creating or deleting its
 * receiving lifeline.
 */
public enum MessageSort {
  SYNCH_CALL("synchCall"),
  ASYNCH_CALL("asynchCall"),
  ASYNCH_SIGNAL("asynchSignal"),
  REPLY("reply"),
  CREATE_MESSAGE("createMessage"),
  DELETE_MESSAGE("deleteMessage");

  private final String jsonName;

  MessageSort(String jsonName) {
    this.jsonName = jsonName;
  }

  public String jsonName() {
    return jsonName;
  }

  public static MessageSort fromJson(String name) {
    for (var value : values()) if (value.jsonName.equals(name)) return value;
    throw new IllegalArgumentException("Unknown message sort: " + name);
  }

  /** "Synchronous call", "Reply", …: how the sort is named in the user interface. */
  public String label() {
    return switch (this) {
      case SYNCH_CALL -> "Synchronous call";
      case ASYNCH_CALL -> "Asynchronous call";
      case ASYNCH_SIGNAL -> "Asynchronous signal";
      case REPLY -> "Reply";
      case CREATE_MESSAGE -> "Create message";
      case DELETE_MESSAGE -> "Delete message";
    };
  }
}
