package br.pucrs.pulsepass.iam.domain;

/** Brazilian CPF (11 digits) or CNPJ (14 digits) with check digits; punctuation is ignored. */
public final class TaxId {
  private TaxId() {}

  public static String normalize(String value) {
    String digits = value == null ? "" : value.replaceAll("[\\s./-]", "");
    if (!digits.matches("\\d{11}|\\d{14}")
        || digits.chars().distinct().count() == 1
        || !checkDigitsMatch(digits)) throw DomainViolation.invalid("Informe um CPF ou CNPJ válido.");
    return digits;
  }

  public static String format(String digits) {
    if (digits == null) return null;
    if (digits.length() == 11)
      return digits.replaceFirst("(\\d{3})(\\d{3})(\\d{3})(\\d{2})", "$1.$2.$3-$4");
    if (digits.length() == 14)
      return digits.replaceFirst("(\\d{2})(\\d{3})(\\d{3})(\\d{4})(\\d{2})", "$1.$2.$3/$4-$5");
    return digits;
  }

  static boolean checkDigitsMatch(String digits) {
    if (digits.length() == 11)
      return cpfDigit(digits, 9) == digit(digits, 9) && cpfDigit(digits, 10) == digit(digits, 10);
    return cnpjDigit(digits, 12) == digit(digits, 12) && cnpjDigit(digits, 13) == digit(digits, 13);
  }

  private static int cpfDigit(String digits, int length) {
    int sum = 0;
    for (int i = 0; i < length; i++) sum += digit(digits, i) * (length + 1 - i);
    int rest = sum * 10 % 11;
    return rest == 10 ? 0 : rest;
  }

  private static int cnpjDigit(String digits, int length) {
    int sum = 0;
    int weight = length - 7;
    for (int i = 0; i < length; i++) {
      sum += digit(digits, i) * weight;
      weight = weight == 2 ? 9 : weight - 1;
    }
    int rest = sum % 11;
    return rest < 2 ? 0 : 11 - rest;
  }

  private static int digit(String digits, int index) {
    return digits.charAt(index) - '0';
  }
}
