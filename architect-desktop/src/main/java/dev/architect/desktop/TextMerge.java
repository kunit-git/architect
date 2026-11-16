package dev.architect.desktop;

import java.util.*;

/**
 * A line-based three-way merge: the edits from {@code base} to {@code ours} applied to {@code
 * theirs}. A text view uses it to carry the user's unapplied edits over a model change: the base is
 * the text the user started from, theirs the model's new print.
 */
final class TextMerge {
  private TextMerge() {}

  /**
   * The merged text, or the 1-based lines of {@code ours} where both sides changed the same text.
   */
  record Result(String text, List<Integer> conflicts) {
    boolean clean() {
      return conflicts.isEmpty();
    }
  }

  /** Middles larger than this (lines × lines) are not diffed: the merge reports a conflict. */
  private static final long MAX_CELLS = 25_000_000L;

  static Result merge(String base, String ours, String theirs) {
    if (ours.equals(base)) return new Result(theirs, List.of());
    if (theirs.equals(base) || theirs.equals(ours)) return new Result(ours, List.of());
    var o = lines(base);
    var a = lines(ours);
    var b = lines(theirs);
    var toA = match(o, a);
    var toB = match(o, b);
    if (toA == null || toB == null) return new Result(ours, List.of(1));
    var out = new StringBuilder();
    var conflicts = new ArrayList<Integer>();
    int i = 0, ia = 0, ib = 0;
    while (i < o.size() || ia < a.size() || ib < b.size()) {
      // A stable line: unchanged on both sides.
      if (i < o.size() && toA[i] == ia && toB[i] == ib) {
        out.append(o.get(i));
        i++;
        ia++;
        ib++;
        continue;
      }
      // Lines one side inserted before a base line it kept, where the other side inserted none.
      if (i < o.size()) {
        boolean insertedA = toA[i] > ia, insertedB = toB[i] > ib;
        if (insertedA && !insertedB) {
          a.subList(ia, toA[i]).forEach(out::append);
          ia = toA[i];
          continue;
        }
        if (insertedB && !insertedA) {
          b.subList(ib, toB[i]).forEach(out::append);
          ib = toB[i];
          continue;
        }
      }
      // The next base line both sides kept ends the unstable chunk.
      int j = i;
      while (j < o.size() && (toA[j] < 0 || toB[j] < 0)) j++;
      int ea = j < o.size() ? toA[j] : a.size();
      int eb = j < o.size() ? toB[j] : b.size();
      var chunkO = o.subList(i, j);
      var chunkA = a.subList(ia, ea);
      var chunkB = b.subList(ib, eb);
      if (chunkA.equals(chunkO)) chunkB.forEach(out::append);
      else if (chunkB.equals(chunkO) || chunkA.equals(chunkB)) chunkA.forEach(out::append);
      else {
        conflicts.add(ia + 1);
        chunkA.forEach(out::append);
      }
      i = j;
      ia = ea;
      ib = eb;
    }
    return new Result(out.toString(), List.copyOf(conflicts));
  }

  /** The lines of {@code text}, each with its line break. */
  static List<String> lines(String text) {
    var out = new ArrayList<String>();
    int start = 0;
    for (int k = 0; k < text.length(); k++)
      if (text.charAt(k) == '\n') {
        out.add(text.substring(start, k + 1));
        start = k + 1;
      }
    if (start < text.length()) out.add(text.substring(start));
    return out;
  }

  /**
   * For each line of {@code o}, the line of {@code x} it is matched to by a longest common
   * subsequence, or -1; null when the changed middle is too large to diff.
   */
  private static int[] match(List<String> o, List<String> x) {
    var to = new int[o.size()];
    Arrays.fill(to, -1);
    int prefix = 0;
    while (prefix < o.size() && prefix < x.size() && o.get(prefix).equals(x.get(prefix))) {
      to[prefix] = prefix;
      prefix++;
    }
    int suffix = 0;
    while (suffix < o.size() - prefix
        && suffix < x.size() - prefix
        && o.get(o.size() - 1 - suffix).equals(x.get(x.size() - 1 - suffix))) {
      to[o.size() - 1 - suffix] = x.size() - 1 - suffix;
      suffix++;
    }
    int n = o.size() - prefix - suffix, m = x.size() - prefix - suffix;
    if (n == 0 || m == 0) return to;
    if ((long) n * m > MAX_CELLS) return null;
    // Lengths of the longest common subsequences of the suffixes of both middles.
    var len = new int[n + 1][m + 1];
    for (int p = n - 1; p >= 0; p--)
      for (int q = m - 1; q >= 0; q--)
        len[p][q] =
            o.get(prefix + p).equals(x.get(prefix + q))
                ? len[p + 1][q + 1] + 1
                : Math.max(len[p + 1][q], len[p][q + 1]);
    int p = 0, q = 0;
    while (p < n && q < m) {
      if (o.get(prefix + p).equals(x.get(prefix + q))) {
        to[prefix + p] = prefix + q;
        p++;
        q++;
      } else if (len[p + 1][q] >= len[p][q + 1]) p++;
      else q++;
    }
    return to;
  }
}
