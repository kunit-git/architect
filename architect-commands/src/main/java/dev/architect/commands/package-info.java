/**
 * Editing for Architect: typed {@link dev.architect.commands.Command}s applied as atomic, undoable
 * transactions by {@link dev.architect.commands.ModelEditor}, and {@link
 * dev.architect.commands.ModelSession}, which binds an editor to a locked model directory with
 * dirty tracking, journaled saves, external-change reconciliation and recovery. {@code
 * PrototypeSession} is the disposable Phase 0 toolkit spike.
 */
package dev.architect.commands;
