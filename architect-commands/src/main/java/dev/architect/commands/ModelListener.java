package dev.architect.commands;

/**
 * Receives {@link ModelChange} notifications, synchronously and in revision order, on the thread
 * that made the change. Listeners must return quickly and must not edit, save, reload, recover or
 * close the session from the callback (schedule follow-up work instead); exceptions they throw are
 * passed to the thread's uncaught-exception handler and do not undo the change.
 */
@FunctionalInterface
public interface ModelListener {
  void modelChanged(ModelChange change);
}
