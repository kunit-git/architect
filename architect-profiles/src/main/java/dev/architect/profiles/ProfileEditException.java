package dev.architect.profiles;

/** A {@link ProfileEdit} that cannot be applied to a {@link ProfileDraft}, with a stable code. */
public final class ProfileEditException extends RuntimeException {
  private final String code;

  public ProfileEditException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
