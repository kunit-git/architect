package dev.architect.profiles;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import javax.imageio.ImageIO;

/** A drawable inline icon, shared by icon selection and notation rendering. */
public record IconImage(byte[] png, VectorSymbol vector) {
  private static final String PNG_DATA = "data:image/png;base64,";
  private static final int MAX_PIXELS = 512;

  /** Unsupported SVG, invalid PNG and external locations have no drawable icon. */
  public static Optional<IconImage> parse(String value) {
    var content = value.strip();
    if (content.startsWith("<")) {
      var parsed = VectorSymbol.parse(content.getBytes(StandardCharsets.UTF_8));
      return parsed.ok() && !parsed.symbol().figures().isEmpty()
          ? Optional.of(new IconImage(null, parsed.symbol()))
          : Optional.empty();
    }
    if (!content.startsWith(PNG_DATA)) return Optional.empty();
    try {
      var bytes = Base64.getMimeDecoder().decode(content.substring(PNG_DATA.length()));
      if (bytes.length < 24 || bytes.length > 1 << 20) return Optional.empty();
      var header = new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
      if (!Arrays.equals(Arrays.copyOf(bytes, 8), header)) return Optional.empty();
      var b = ByteBuffer.wrap(bytes);
      int width = b.getInt(16), height = b.getInt(20);
      if (width <= 0 || height <= 0 || width > MAX_PIXELS || height > MAX_PIXELS)
        return Optional.empty();
      var image = ImageIO.read(new ByteArrayInputStream(bytes));
      return image == null ? Optional.empty() : Optional.of(new IconImage(bytes, null));
    } catch (IllegalArgumentException | IOException e) {
      return Optional.empty();
    }
  }
}
