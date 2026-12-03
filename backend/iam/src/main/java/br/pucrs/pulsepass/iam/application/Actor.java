package br.pucrs.pulsepass.iam.application;

/** Who performs an action: a Keycloak subject with its username, or the IAM service itself. */
public record Actor(String id, String name) {
  public static final Actor SYSTEM = new Actor("iam", "iam");

  public Actor {
    if (id == null || id.isBlank()) throw new IllegalArgumentException("Ator obrigatório");
    if (name == null || name.isBlank()) name = id;
  }
}
