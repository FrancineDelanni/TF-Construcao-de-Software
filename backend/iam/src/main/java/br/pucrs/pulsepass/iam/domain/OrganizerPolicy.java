package br.pucrs.pulsepass.iam.domain;

import static br.pucrs.pulsepass.iam.domain.OrganizerStatus.*;

/**
 * Organizer lifecycle. Only ACTIVE grants the Organizador role; REMOVED is terminal and keeps the
 * registration for history (events and audit still reference it).
 */
public final class OrganizerPolicy {
  public static final int MAX_REASON = 300;

  private OrganizerPolicy() {}

  public static OrganizerStatus suspend(OrganizerStatus current) {
    if (current != ACTIVE) throw DomainViolation.conflict("Somente organizador ativo pode ser suspenso.");
    return SUSPENDED;
  }

  public static OrganizerStatus reactivate(OrganizerStatus current) {
    if (current != SUSPENDED)
      throw DomainViolation.conflict("Somente organizador suspenso pode ser reativado.");
    return ACTIVE;
  }

  public static OrganizerStatus remove(OrganizerStatus current) {
    if (current == REMOVED) throw DomainViolation.conflict("Organizador já foi removido.");
    return REMOVED;
  }

  public static void requireEditable(OrganizerStatus current) {
    if (current == REMOVED)
      throw DomainViolation.conflict("Cadastro removido não pode ser alterado.");
  }

  public static boolean grantsRole(OrganizerStatus status) {
    return status == ACTIVE;
  }

  /** Suspensions, removals and account blocks require a justification kept in the audit trail. */
  public static String reason(String reason) {
    String value = reason == null ? "" : reason.strip();
    if (value.isEmpty() || value.length() > MAX_REASON)
      throw DomainViolation.invalid("Informe o motivo (até " + MAX_REASON + " caracteres).");
    return value;
  }
}
