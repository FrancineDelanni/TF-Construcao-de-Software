package br.pucrs.pulsepass.common.security;

import java.util.List;

/** Realm roles issued by Keycloak; business roles are the four profiles of the statement. */
public final class Roles {
  public static final String CLIENTE = "Cliente";
  public static final String ORGANIZADOR = "Organizador";
  public static final String OPERADOR = "Operador";
  public static final String ADMIN = "Admin";
  public static final String SERVICE_ORDERS = "ServiceOrders";
  public static final List<String> BUSINESS = List.of(CLIENTE, ORGANIZADOR, OPERADOR, ADMIN);

  private Roles() {}
}
