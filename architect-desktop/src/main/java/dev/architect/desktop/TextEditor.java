package dev.architect.desktop;

import dev.architect.commands.generic.TextEdits;
import dev.architect.model.Diagnostic;
import dev.architect.model.Severity;
import dev.architect.profiles.TextNotation;
import dev.architect.profiles.model.Snapshot;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Position;
import javax.swing.text.Segment;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.Theme;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.TokenMakerBase;
import org.fife.ui.rsyntaxtextarea.parser.AbstractParser;
import org.fife.ui.rsyntaxtextarea.parser.DefaultParseResult;
import org.fife.ui.rsyntaxtextarea.parser.DefaultParserNotice;
import org.fife.ui.rsyntaxtextarea.parser.ParseResult;
import org.fife.ui.rtextarea.RTextScrollPane;

/**
 * The editor tab of a text view (ADR 0018, phase 6): the members of the view's owner in the
 * profile's textual notation, edited as text and applied to the model as one undoable edit.
 *
 * <ul>
 *   <li>Highlighting comes from the notation's tokens; errors of the text are underlined and listed
 *       in Problems as the user types, from a check that runs in the background.
 *   <li>The caret selects the element it is in, and selecting an element elsewhere moves the caret
 *       to it.
 *   <li><em>Apply</em> (Ctrl/Cmd+Enter) reads the text against the model: a text with errors is
 *       refused, otherwise it is one edit, refused like any other when it introduces structural
 *       problems. Ctrl/Cmd+S stays the model's Save.
 *   <li>While the text is unedited it follows the model. When the model changes under an edited
 *       text, a banner offers to reload it or to re-apply the edits: they are merged into the new
 *       print, line by line, and applied.
 *   <li>Library content is read-only.
 * </ul>
 */
final class TextEditor extends ViewEditor {
  /** The background checks of all text views, one at a time. */
  private static final ExecutorService CHECKS =
      Executors.newSingleThreadExecutor(
          r -> {
            var t = new Thread(r, "architect-text-check");
            t.setDaemon(true);
            return t;
          });

  /** Milliseconds of typing pause before the text is checked. */
  static final int CHECK_DELAY = 600;

  private final Document document = new Document();
  final RSyntaxTextArea area = new RSyntaxTextArea(document);
  private final JPanel banner = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 2));
  private final JLabel bannerText = new JLabel();
  final JButton apply;
  private final Notices notices = new Notices();
  private final Timer checkTimer;
  private final WhenShown reprint;
  private Consumer<List<Diagnostic>> problems = d -> {};

  private TextNotation notation;
  private UUID scope;

  /** The print the text was last loaded from, the model it was printed from, and its spans. */
  private TextNotation.Rendering printed;

  private Snapshot printedFrom;
  private Map<UUID, Position[]> spans = Map.of();

  /** The latest check: of which text, against which model, and its result. */
  private String checkedText;

  private Snapshot checkedAgainst;
  private TextNotation.TextChange checked;

  /** Set while the editor itself changes the text or the model, so it does not react to that. */
  private boolean updating;

  private UUID caretElement;

  TextEditor(ModelHost host, UUID diagramId) {
    super(host, diagramId);
    area.setCodeFoldingEnabled(false);
    area.setAntiAliasingEnabled(true);
    area.setTabSize(4);
    area.setTabsEmulated(true);
    area.getAccessibleContext().setAccessibleName("Text");
    theme();
    area.addParser(notices);
    var scroll = new RTextScrollPane(area);
    scroll.setLineNumbersEnabled(true);
    add(scroll, BorderLayout.CENTER);

    var row = toolbarRow();
    String shortcut =
        (Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() & KeyEvent.META_DOWN_MASK) != 0
            ? "⌘↵"
            : "Ctrl+Enter";
    apply = button("Apply", "Apply the text to the model (" + shortcut + ")", this::apply);
    row.add(apply);
    row.add(button("Reload", "Discard the edits and show the model's text", this::reload));
    banner.add(bannerText);
    banner.add(button("Reload", "Discard your edits and show the model's new text", this::reload));
    banner.add(
        button(
            "Re-apply",
            "Merge your edits into the model's new text and apply them",
            this::reapply));
    banner.setBackground(new Color(0xFFF4CE));
    banner.setOpaque(true);
    banner.setVisible(false);
    banner.setAlignmentX(LEFT_ALIGNMENT);
    toolbar.add(banner);

    Keys.bind(
        area,
        KeyEvent.VK_ENTER,
        Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx(),
        "architect-apply-text",
        this::apply);
    checkTimer = new Timer(CHECK_DELAY, e -> check());
    checkTimer.setRepeats(false);
    document.addDocumentListener(
        new DocumentListener() {
          @Override
          public void insertUpdate(DocumentEvent e) {
            edited();
          }

          @Override
          public void removeUpdate(DocumentEvent e) {
            edited();
          }

          @Override
          public void changedUpdate(DocumentEvent e) {}
        });
    area.addCaretListener(e -> caretMoved());
    reprint = new WhenShown(this, this::load);
    load();
  }

  /** Called with the text's diagnostics whenever they change, for the problems view. */
  void onProblems(Consumer<List<Diagnostic>> listener) {
    problems = Objects.requireNonNull(listener);
  }

  // ------------------------------------------------------------------ ViewEditor

  @Override
  boolean refresh() {
    var d = diagram().orElse(null);
    if (d == null || snapshot().item(d.ownerId()).isEmpty()) return false;
    if (updating || snapshot() == printedFrom) return true;
    if (dirty()) {
      bannerText.setText(
          "The model changed since this text was shown. Reload it, or re-apply your edits to the"
              + " new model.");
      banner.setVisible(true);
      revalidate();
    } else reprint.request();
    return true;
  }

  @Override
  List<UUID> selectedItems() {
    var at = elementAt(area.getCaretPosition());
    return at == null ? List.of() : List.of(at);
  }

  @Override
  void reveal(UUID item) {
    var span = spans.get(item);
    if (span == null) return;
    updating = true;
    try {
      caretElement = item;
      area.setCaretPosition(Math.min(span[0].getOffset(), document.getLength()));
      scrollToCaret();
    } finally {
      updating = false;
    }
  }

  // ------------------------------------------------------------------ state

  /** True when the text differs from the model's print it was loaded from. */
  boolean dirty() {
    return printed != null && !buffer().equals(printed.text());
  }

  /** The text, after a reprint that waited for the tab to be shown; for tests and scripts. */
  String text() {
    reprint.flush();
    return buffer();
  }

  /** The text as it is in the editor. */
  private String buffer() {
    try {
      return document.getText(0, document.getLength());
    } catch (BadLocationException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The banner's message, or "" when it is hidden; for tests. */
  String bannerText() {
    return banner.isVisible() ? bannerText.getText() : "";
  }

  /** The diagnostics underlined in the text. */
  List<TextNotation.TextDiagnostic> diagnostics() {
    return notices.diagnostics;
  }

  /** Replaces the text as if typed; for tests and scripted runs. */
  void setText(String text) {
    area.setText(text);
  }

  /** Runs a pending check now, on this thread; for tests. */
  void checkNow() {
    checkTimer.stop();
    var text = buffer();
    showCheck(text, snapshot(), read(text, snapshot()));
  }

  // ------------------------------------------------------------------ loading

  /** Shows the model's current text, keeping the caret in the element it was in. */
  private void load() {
    var d = diagram().orElse(null);
    if (d == null) return;
    var s = snapshot();
    notation = TextEdits.notation(s, d).orElse(null);
    scope = d.ownerId();
    if (notation == null) {
      area.setEditable(false);
      apply.setEnabled(false);
      summary.setText("This view needs a text notation that is not installed");
      return;
    }
    var keep = caretElement;
    int within =
        keep != null && spans.containsKey(keep)
            ? area.getCaretPosition() - spans.get(keep)[0].getOffset()
            : -1;
    int line = area.getCaretLineNumber();
    var view = area.getVisibleRect();
    printed = TextEdits.print(notation, s, scope);
    printedFrom = s;
    updating = true;
    try {
      area.setText(printed.text());
      area.discardAllEdits();
      var tracked = new HashMap<UUID, Position[]>();
      for (var e : printed.spans().entrySet())
        try {
          tracked.put(
              e.getKey(),
              new Position[] {
                document.createPosition(e.getValue().start()),
                document.createPosition(e.getValue().end())
              });
        } catch (BadLocationException ignored) {
          // A span outside the text is not tracked.
        }
      spans = tracked;
      int caret;
      if (keep != null && spans.containsKey(keep))
        caret = spans.get(keep)[0].getOffset() + Math.max(0, within);
      else {
        var root = document.getDefaultRootElement();
        caret = root.getElement(Math.min(line, root.getElementCount() - 1)).getStartOffset();
      }
      area.setCaretPosition(Math.min(caret, document.getLength()));
      area.scrollRectToVisible(view);
    } finally {
      updating = false;
    }
    var resident = s.environment().isResident(scope);
    area.setEditable(!resident);
    apply.setEnabled(!resident);
    banner.setVisible(false);
    checked = null;
    checkedText = printed.text();
    checkedAgainst = s;
    notices.show(List.of());
    summary.setText(
        resident
            ? "Library content is read-only"
            : printed.spans().size() + " element(s). " + apply.getToolTipText() + ".");
  }

  private void reload() {
    reprint.cancel();
    load();
    host.setStatus("Reloaded the model's text");
  }

  // ------------------------------------------------------------------ checking

  private void edited() {
    if (updating) return;
    // Highlighting is computed for the whole text: lines below an edit may change too.
    SwingUtilities.invokeLater(area::repaint);
    notices.show(List.of());
    checkTimer.restart();
  }

  /** Checks the text in the background; the result is shown if the text is still the same. */
  private void check() {
    if (notation == null) return;
    var text = buffer();
    var against = snapshot();
    if (text.equals(checkedText) && against == checkedAgainst) return;
    var previous = printedFrom == against ? printed : null;
    var n = notation;
    var at = scope;
    CHECKS.execute(
        () -> {
          TextNotation.TextChange change;
          try {
            change = TextEdits.read(n, against, at, text, previous, UUID::randomUUID);
          } catch (RuntimeException e) {
            return;
          }
          var result = change;
          SwingUtilities.invokeLater(
              () -> {
                if (text.equals(buffer()) && host.workspace().isOpen() && snapshot() == against)
                  showCheck(text, against, result);
              });
        });
  }

  private void showCheck(String text, Snapshot against, TextNotation.TextChange change) {
    checkedText = text;
    checkedAgainst = against;
    checked = change;
    notices.show(change.diagnostics());
  }

  /** {@code text} read against {@code model}, reusing the latest check when it is the same. */
  private TextNotation.TextChange read(String text, Snapshot model) {
    if (checked != null && text.equals(checkedText) && model == checkedAgainst) return checked;
    return TextEdits.read(
        notation, model, scope, text, printedFrom == model ? printed : null, UUID::randomUUID);
  }

  // ------------------------------------------------------------------ applying

  /** Applies the text to the model as one edit. */
  void apply() {
    if (notation == null || !area.isEditable()) return;
    if (snapshot() != printedFrom && dirty()) {
      reapply();
      return;
    }
    applyText(buffer());
  }

  /** Merges the user's edits into the model's new text and applies the result. */
  void reapply() {
    if (notation == null) return;
    var mine = buffer();
    var base = printed.text();
    var theirs = TextEdits.print(notation, snapshot(), scope).text();
    var merged = TextMerge.merge(base, mine, theirs);
    if (!merged.clean()) {
      host.setStatus(
          "Your edits and the model's changes overlap at line "
              + merged.conflicts().getFirst()
              + "; reload the text and edit it again");
      return;
    }
    // The merged text is now edited against the model's new print.
    var keepCaret = area.getCaretPosition();
    printed = TextEdits.print(notation, snapshot(), scope);
    printedFrom = snapshot();
    updating = true;
    try {
      area.setText(merged.text());
      area.setCaretPosition(Math.min(keepCaret, document.getLength()));
    } finally {
      updating = false;
    }
    banner.setVisible(false);
    applyText(merged.text());
  }

  private void applyText(String text) {
    if (!dirty() && snapshot() == printedFrom) {
      host.setStatus("The text has no changes to apply");
      return;
    }
    var model = snapshot();
    setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
    TextNotation.TextChange change;
    try {
      change = read(text, model);
    } finally {
      setCursor(null);
    }
    showCheck(text, model, change);
    if (!change.ok()) {
      long errors =
          change.diagnostics().stream().filter(d -> d.severity() == Severity.ERROR).count();
      var first =
          change.diagnostics().stream()
              .filter(d -> d.severity() == Severity.ERROR)
              .findFirst()
              .orElseThrow();
      host.setStatus(
          errors
              + " error(s) in the text, nothing was applied; the first at "
              + position(first.range().start())
              + ": "
              + first.message());
      return;
    }
    if (change.empty()) {
      host.setStatus("The text changes nothing in the model");
      load();
      return;
    }
    if (!change.deletions().isEmpty()) {
      var names = new ArrayList<String>();
      for (var id : change.deletions()) names.add(label(id));
      Collections.sort(names);
      var listed =
          names.size() <= 8
              ? String.join(", ", names)
              : String.join(", ", names.subList(0, 8)) + " and " + (names.size() - 8) + " more";
      if (!host.dialogs()
          .confirm(
              "Apply text",
              "The text no longer holds "
                  + names.size()
                  + " element(s), which applying it deletes from the model with their contents"
                  + " and diagram shapes: "
                  + listed
                  + ".")) return;
    }
    boolean applied;
    updating = true;
    try {
      applied = run("Edit text", List.of(TextEdits.edit(change)));
    } finally {
      updating = false;
    }
    if (!applied) return;
    load();
    host.setStatus(
        "Applied the text: "
            + change.records().size()
            + " element(s) written, "
            + change.deletions().size()
            + " deleted");
  }

  // ------------------------------------------------------------------ selection

  private void caretMoved() {
    if (updating) return;
    var at = elementAt(area.getCaretPosition());
    if (at == null || at.equals(caretElement)) return;
    caretElement = at;
    if (snapshot().item(at).isPresent()) selected(at);
  }

  /** The innermost element whose printed range (as edited since) contains {@code offset}. */
  private UUID elementAt(int offset) {
    UUID best = null;
    int bestLength = Integer.MAX_VALUE;
    for (var e : spans.entrySet()) {
      int start = e.getValue()[0].getOffset(), end = e.getValue()[1].getOffset();
      if (start <= offset && offset <= end && end - start < bestLength) {
        best = e.getKey();
        bestLength = end - start;
      }
    }
    return best;
  }

  private void scrollToCaret() {
    try {
      var r = area.modelToView2D(area.getCaretPosition());
      if (r != null) area.scrollRectToVisible(r.getBounds());
    } catch (BadLocationException ignored) {
      // The caret is always within the text.
    }
  }

  /** {@code line:column} of an offset, both from 1. */
  private String position(int offset) {
    var root = document.getDefaultRootElement();
    int clamped = Math.min(Math.max(0, offset), document.getLength());
    int line = root.getElementIndex(clamped);
    return (line + 1) + ":" + (clamped - root.getElement(line).getStartOffset() + 1);
  }

  private void theme() {
    var bg = UIManager.getColor("TextArea.background");
    boolean dark =
        bg != null && (0.299 * bg.getRed() + 0.587 * bg.getGreen() + 0.114 * bg.getBlue()) < 128;
    var name = dark ? "dark.xml" : "idea.xml";
    try (var in = RSyntaxTextArea.class.getResourceAsStream("themes/" + name)) {
      if (in != null) Theme.load(in).apply(area);
    } catch (java.io.IOException ignored) {
      // The default colors stay.
    }
  }

  // ------------------------------------------------------------------ highlighting

  /**
   * The text, with a version that changes on every edit, highlighted with the notation's tokens.
   */
  private final class Document extends RSyntaxDocument {
    private long version;
    private long lexed = -1;
    private List<TextNotation.Token> tokens = List.of();

    Document() {
      super(SyntaxConstants.SYNTAX_STYLE_NONE);
      setSyntaxStyle(new Tokens());
    }

    @Override
    protected void fireInsertUpdate(DocumentEvent e) {
      version++;
      super.fireInsertUpdate(e);
    }

    @Override
    protected void fireRemoveUpdate(DocumentEvent e) {
      version++;
      super.fireRemoveUpdate(e);
    }

    /** The tokens of the whole text, lexed again after an edit. */
    List<TextNotation.Token> tokens() {
      if (lexed != version) {
        lexed = version;
        tokens = notation == null ? List.of() : notation.tokens(buffer());
      }
      return tokens;
    }
  }

  /** Splits a line into the notation's tokens, which are lexed for the whole text at once. */
  private final class Tokens extends TokenMakerBase {
    @Override
    public int getLastTokenTypeOnLine(Segment text, int initialTokenType) {
      return Token.NULL;
    }

    @Override
    public Token getTokenList(Segment text, int initialTokenType, int startOffset) {
      resetTokenList();
      var all = document.tokens();
      int lineEnd = startOffset + text.count;
      // The first token that ends after the line starts.
      int lo = 0, hi = all.size();
      while (lo < hi) {
        int mid = (lo + hi) >>> 1;
        if (all.get(mid).range().end() <= startOffset) lo = mid + 1;
        else hi = mid;
      }
      int at = startOffset;
      for (int k = lo; k < all.size() && at < lineEnd; k++) {
        var t = all.get(k);
        int start = Math.max(t.range().start(), startOffset);
        int end = Math.min(t.range().end(), lineEnd);
        if (start >= lineEnd) break;
        if (end <= start) continue;
        if (start > at) gap(text, startOffset, at, start);
        add(text, startOffset, start, end, type(t.kind()));
        at = end;
      }
      if (at < lineEnd) gap(text, startOffset, at, lineEnd);
      addNullToken();
      return firstToken;
    }

    private void gap(Segment text, int lineStart, int from, int to) {
      boolean blank = true;
      for (int k = from; k < to && blank; k++)
        blank = Character.isWhitespace(text.array[text.offset + k - lineStart]);
      add(text, lineStart, from, to, blank ? Token.WHITESPACE : Token.IDENTIFIER);
    }

    private void add(Segment text, int lineStart, int from, int to, int type) {
      int base = text.offset - lineStart;
      addToken(text.array, base + from, base + to - 1, type, from);
    }

    private static int type(String kind) {
      return switch (kind) {
        case "keyword" -> Token.RESERVED_WORD;
        case "number" -> Token.LITERAL_NUMBER_DECIMAL_INT;
        case "string" -> Token.LITERAL_STRING_DOUBLE_QUOTE;
        case "comment" -> Token.COMMENT_MULTILINE;
        case "operator" -> Token.OPERATOR;
        default -> Token.IDENTIFIER;
      };
    }
  }

  // ------------------------------------------------------------------ diagnostics

  /** Underlines the latest check's diagnostics; RSyntaxTextArea asks for them after edits. */
  private final class Notices extends AbstractParser {
    List<TextNotation.TextDiagnostic> diagnostics = List.of();

    void show(List<TextNotation.TextDiagnostic> list) {
      boolean changed = !list.equals(diagnostics);
      diagnostics = List.copyOf(list);
      if (!changed) return;
      area.forceReparsing(this);
      var name = diagram().map(d -> d.name()).orElse("Text view");
      var out = new ArrayList<Diagnostic>();
      for (var d : diagnostics)
        out.add(
            new Diagnostic(
                d.severity(),
                d.severity() == Severity.ERROR ? "TEXT_INVALID" : "TEXT_WARNING",
                d.message(),
                name + " " + position(d.range().start()),
                List.of(diagramId)));
      problems.accept(out);
    }

    @Override
    public ParseResult parse(RSyntaxDocument doc, String style) {
      var result = new DefaultParseResult(this);
      var root = doc.getDefaultRootElement();
      result.setParsedLines(0, root.getElementCount() - 1);
      for (var d : diagnostics) {
        int start = Math.min(d.range().start(), doc.getLength());
        int length = Math.max(1, Math.min(d.range().end(), doc.getLength()) - start);
        var notice =
            new DefaultParserNotice(this, d.message(), root.getElementIndex(start), start, length);
        notice.setLevel(
            d.severity() == Severity.ERROR
                ? org.fife.ui.rsyntaxtextarea.parser.ParserNotice.Level.ERROR
                : org.fife.ui.rsyntaxtextarea.parser.ParserNotice.Level.WARNING);
        result.addNotice(notice);
      }
      return result;
    }
  }
}
