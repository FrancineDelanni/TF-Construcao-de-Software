package br.pucrs.pulsepass.iam.application;

import java.util.regex.Pattern;

/** Keycloak subjects are opaque identifiers; anything else is rejected before reaching the API. */
final class Subjects {
  private static final Pattern SUBJECT = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9-]{0,63}$");

  private Subjects() {}

  static String require(String subjectId) {
    if (subjectId == null || !SUBJECT.matcher(subjectId).matches())
      throw new IamException(400, "Identificador de conta inválido.");
    return subjectId;
  }
}
