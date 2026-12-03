package br.pucrs.pulsepass.iam.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/** Registration data kept by IAM; the password and login stay exclusively in Keycloak. */
public record OrganizerProfile(
    String displayName, String document, String contactEmail, String phone) {
  private static final Pattern EMAIL =
      Pattern.compile("^[^\\s@]{1,64}@[^\\s@.]+(\\.[^\\s@.]+)*\\.[^\\s@.]{2,}$");
  private static final Pattern PHONE = Pattern.compile("^[0-9+() -]{8,30}$");

  public static OrganizerProfile of(
      String displayName, String document, String contactEmail, String phone) {
    String name = clean(displayName);
    if (name == null || name.length() < 2 || name.length() > 120)
      throw DomainViolation.invalid("Informe o nome do organizador (2 a 120 caracteres).");
    String email = clean(contactEmail);
    if (email == null || email.length() > 254 || !EMAIL.matcher(email).matches())
      throw DomainViolation.invalid("Informe um e-mail de contato válido.");
    String telephone = clean(phone);
    if (telephone != null && !PHONE.matcher(telephone).matches())
      throw DomainViolation.invalid("Informe um telefone válido (8 a 30 caracteres).");
    return new OrganizerProfile(
        name, TaxId.normalize(document), email.toLowerCase(Locale.ROOT), telephone);
  }

  private static String clean(String value) {
    if (value == null) return null;
    String stripped = value.strip().replaceAll("\\s+", " ");
    return stripped.isEmpty() ? null : stripped;
  }
}
