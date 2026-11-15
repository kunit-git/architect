package dev.architect.profile.kerml.syntax;

import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.JsonArray;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A KerML project interchange archive ({@code .kpar}, KerML 1.0 §10.3): a zip of textual notation
 * files with {@code .project.json} (name, version, the projects it uses) and {@code .meta.json} (an
 * index from top-level package names to files). It is read without extracting anything.
 *
 * <p>Published archives are not fully consistent (ADR 0016): an index may name a file the archive
 * lacks, and macOS adds {@code .DS_Store} files and a {@code __MACOSX/} folder. Platform junk is
 * ignored; every mismatch between the index and the files is a problem, never a crash.
 */
public record Kpar(
    String name,
    String version,
    List<Usage> usage,
    SortedMap<String, String> index,
    SortedMap<String, String> sources,
    List<String> problems) {
  /** A project this one uses, by resource URL and version constraint. */
  public record Usage(String resource, String versionConstraint) {}

  /** Entries larger than this are refused, so a hostile archive cannot exhaust memory. */
  public static final int MAX_ENTRY = 16 << 20;

  /** All entries together may not exceed this. */
  public static final long MAX_TOTAL = 64L << 20;

  public Kpar {
    usage = List.copyOf(usage);
    index = Collections.unmodifiableSortedMap(new TreeMap<>(index));
    sources = Collections.unmodifiableSortedMap(new TreeMap<>(sources));
    problems = List.copyOf(problems);
  }

  /** True for entries that are platform metadata, not content. */
  static boolean junk(String path) {
    var file = path.substring(path.lastIndexOf('/') + 1);
    return path.startsWith("__MACOSX/")
        || path.contains("/__MACOSX/")
        || file.equals(".DS_Store")
        || file.startsWith("._");
  }

  /** Reads an archive; {@code origin} names it in problems. */
  public static Kpar read(byte[] bytes, String origin) {
    var problems = new ArrayList<String>();
    var files = new TreeMap<String, byte[]>();
    long total = 0;
    try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      ZipEntry e;
      while ((e = zip.getNextEntry()) != null) {
        var path = e.getName().replace('\\', '/');
        if (e.isDirectory() || junk(path)) continue;
        var data = zip.readNBytes(MAX_ENTRY + 1);
        if (data.length > MAX_ENTRY) {
          problems.add(origin + ": " + path + " is larger than " + MAX_ENTRY + " bytes");
          return new Kpar("", "", List.of(), new TreeMap<>(), new TreeMap<>(), problems);
        }
        total += data.length;
        if (total > MAX_TOTAL) {
          problems.add(origin + ": the archive is larger than " + MAX_TOTAL + " bytes");
          return new Kpar("", "", List.of(), new TreeMap<>(), new TreeMap<>(), problems);
        }
        if (files.put(path, data) != null) problems.add(origin + ": " + path + " appears twice");
      }
    } catch (IOException ex) {
      problems.add(origin + ": not a readable zip archive (" + ex.getMessage() + ")");
      return new Kpar("", "", List.of(), new TreeMap<>(), new TreeMap<>(), problems);
    }
    // The metadata files may sit in a top-level folder; source paths are relative to it.
    var project =
        files.keySet().stream().filter(p -> p.endsWith(".project.json")).sorted().findFirst();
    var folder = project.map(p -> p.substring(0, p.length() - ".project.json".length())).orElse("");
    String name = "", version = "";
    var usage = new ArrayList<Usage>();
    if (project.isEmpty()) problems.add(origin + ": no .project.json");
    else {
      var json = json(files.get(project.get()), origin + ": .project.json", problems);
      if (json instanceof JsonObject o) {
        name = text(o, "name", origin + ": .project.json", problems);
        version = text(o, "version", origin + ": .project.json", problems);
        if (o.members().get("usage") instanceof JsonArray a)
          for (var u : a.elements())
            if (u instanceof JsonObject uo)
              usage.add(
                  new Usage(
                      text(uo, "resource", origin + ": usage", problems),
                      uo.members().get("versionConstraint") instanceof JsonString s
                          ? s.value()
                          : ""));
      }
    }
    var sources = new TreeMap<String, String>();
    for (var entry : files.entrySet()) {
      var path = entry.getKey();
      if (!path.startsWith(folder)) continue;
      var rel = path.substring(folder.length());
      if (rel.endsWith(".sysml") || rel.endsWith(".kerml")) {
        var text = utf8(entry.getValue());
        if (text == null) problems.add(origin + ": " + rel + " is not UTF-8 text");
        else sources.put(rel, text);
      }
    }
    var index = new TreeMap<String, String>();
    var meta = files.get(folder + ".meta.json");
    if (meta == null) problems.add(origin + ": no .meta.json");
    else if (json(meta, origin + ": .meta.json", problems) instanceof JsonObject o
        && o.members().get("index") instanceof JsonObject idx)
      for (var e : idx.members().entrySet())
        if (e.getValue() instanceof JsonString s) index.put(e.getKey(), s.value());
        else
          problems.add(origin + ": .meta.json index entry " + e.getKey() + " is not a file name");
    for (var e : index.entrySet())
      if (!sources.containsKey(e.getValue()))
        problems.add(
            origin
                + ": the index names "
                + e.getValue()
                + " for "
                + e.getKey()
                + ", which the archive does not contain");
    var indexed = new HashSet<>(index.values());
    for (var file : sources.keySet())
      if (meta != null && !indexed.contains(file))
        problems.add(origin + ": " + file + " is not in the index");
    return new Kpar(name, version, usage, index, sources, problems);
  }

  private static JsonValue json(byte[] bytes, String where, List<String> problems) {
    try {
      return StrictJson.parse(bytes);
    } catch (JsonSyntaxException e) {
      problems.add(where + " is not JSON: " + e.getMessage());
      return null;
    }
  }

  private static String text(JsonObject o, String key, String where, List<String> problems) {
    if (o.members().get(key) instanceof JsonString s) return s.value();
    problems.add(where + " has no " + key);
    return "";
  }

  private static String utf8(byte[] bytes) {
    try {
      var text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(ByteBuffer.wrap(bytes))
              .toString();
      return text.startsWith("﻿") ? text.substring(1) : text;
    } catch (CharacterCodingException e) {
      return null;
    }
  }
}
