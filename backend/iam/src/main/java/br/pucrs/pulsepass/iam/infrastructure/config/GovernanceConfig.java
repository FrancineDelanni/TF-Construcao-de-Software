package br.pucrs.pulsepass.iam.infrastructure.config;

import br.pucrs.pulsepass.iam.domain.AuditChain;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GovernanceConfig {
  /** Fails at startup when AUDIT_SIGNING_KEY is missing or shorter than 256 bits. */
  @Bean
  AuditChain auditChain(GovernanceProperties properties) {
    return AuditChain.fromBase64(properties.auditSigningKey());
  }
}
