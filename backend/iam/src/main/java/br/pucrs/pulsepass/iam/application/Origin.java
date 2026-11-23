package br.pucrs.pulsepass.iam.application;

/** Network origin recorded in the audit trail; INTERNAL marks workers and bootstrap tasks. */
public record Origin(String ipAddress, String userAgent) {
  public static final Origin INTERNAL = new Origin(null, "pulsepass-iam");
}
