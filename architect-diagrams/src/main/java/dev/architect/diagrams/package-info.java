/**
 * Toolkit-independent diagram geometry shared by every model language: points and rectangles, edge
 * routing ({@link dev.architect.diagrams.Routing}), grid snapping and alignment ({@link
 * dev.architect.diagrams.Arrange}), default colors, text size estimates and SVG formatting. The
 * profile-driven scene and its SVG export are in {@link dev.architect.diagrams.profile}. Nothing
 * here is persisted: scenes are derived from the model's view records, and the desktop renders them
 * with Java2D.
 */
package dev.architect.diagrams;
