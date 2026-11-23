package br.pucrs.pulsepass.iam.infrastructure.scheduling;

import br.pucrs.pulsepass.iam.application.GovernanceBootstrap;
import br.pucrs.pulsepass.iam.application.KeycloakAuditImport;
import br.pucrs.pulsepass.iam.application.ProviderSync;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
    name = "pulsepass.iam.workers.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class GovernanceWorkers {
  private static final Logger LOG = LoggerFactory.getLogger(GovernanceWorkers.class);
  private final ProviderSync sync;
  private final KeycloakAuditImport importer;
  private final GovernanceBootstrap bootstrap;

  GovernanceWorkers(ProviderSync sync, KeycloakAuditImport importer, GovernanceBootstrap bootstrap) {
    this.sync = sync;
    this.importer = importer;
    this.bootstrap = bootstrap;
  }

  /** Applies pending role/account decisions to Keycloak; failures are rescheduled with backoff. */
  @Scheduled(
      initialDelayString = "${pulsepass.iam.sync.initial-delay-ms:5000}",
      fixedDelayString = "${pulsepass.iam.sync.delay-ms:2000}")
  public void reconcile() {
    try {
      if (!bootstrap.done()) bootstrap.run();
    } catch (RuntimeException waiting) {
      LOG.info("Bootstrap de organizadores aguardando Keycloak ({})", waiting.getMessage());
    }
    for (int i = 0; i < 5 && sync.processDue() > 0; i++) {
      /* bounded drain per tick */
    }
  }

  @Scheduled(
      initialDelayString = "${pulsepass.iam.audit-import.initial-delay-ms:10000}",
      fixedDelayString = "${pulsepass.iam.audit-import.delay-ms:15000}")
  public void importProviderEvents() {
    try {
      int imported = importer.importPending();
      if (imported > 0) LOG.info("{} evento(s) do Keycloak importado(s) para a auditoria", imported);
    } catch (RuntimeException error) {
      LOG.warn("Importação de eventos do Keycloak adiada ({})", error.getMessage());
    }
  }
}
