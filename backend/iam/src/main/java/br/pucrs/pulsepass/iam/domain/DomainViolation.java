package br.pucrs.pulsepass.iam.domain;

/** A business rule was broken: invalid data (422) or a transition that conflicts with state (409). */
public class DomainViolation extends RuntimeException {
  public enum Kind {
    INVALID,
    CONFLICT
  }

  private final Kind kind;

  private DomainViolation(Kind kind, String message) {
    super(message);
    this.kind = kind;
  }

  public static DomainViolation invalid(String message) {
    return new DomainViolation(Kind.INVALID, message);
  }

  public static DomainViolation conflict(String message) {
    return new DomainViolation(Kind.CONFLICT, message);
  }

  public Kind kind() {
    return kind;
  }
}
