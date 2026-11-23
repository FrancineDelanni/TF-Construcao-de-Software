package br.pucrs.pulsepass.iam;

import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties;
import br.pucrs.pulsepass.iam.infrastructure.config.IamProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/** IAM keeps its own security chains; from common it reuses only the outbox infrastructure. */
@EnableScheduling
@SpringBootApplication(
    scanBasePackages = {"br.pucrs.pulsepass.iam", "br.pucrs.pulsepass.common.messaging"})
@EnableConfigurationProperties({IamProperties.class, GovernanceProperties.class})
public class IamApplication {
  public static void main(String[] args) {
    SpringApplication.run(IamApplication.class, args);
  }
}
