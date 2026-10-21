package dev.architect.storage;

import java.io.IOException;

/** Another process (or another session in this process) holds the model's write lock. */
public final class ModelLockedException extends IOException {
  public ModelLockedException(String message) {
    super(message);
  }
}
