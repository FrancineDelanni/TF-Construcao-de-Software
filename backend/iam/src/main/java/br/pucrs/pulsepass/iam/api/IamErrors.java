package br.pucrs.pulsepass.iam.api;

import br.pucrs.pulsepass.iam.application.IamException;
import br.pucrs.pulsepass.iam.domain.DomainViolation;
import jakarta.servlet.ServletException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class IamErrors {
  private static final Logger LOG = LoggerFactory.getLogger(IamErrors.class);

  @ExceptionHandler(IamException.class)
  ResponseEntity<?> known(IamException error) {
    return message(error.status(), error.getMessage());
  }

  @ExceptionHandler(DomainViolation.class)
  ResponseEntity<?> rule(DomainViolation error) {
    return message(error.kind() == DomainViolation.Kind.INVALID ? 422 : 409, error.getMessage());
  }

  @ExceptionHandler(DuplicateKeyException.class)
  ResponseEntity<?> duplicate(DuplicateKeyException error) {
    return message(409, "Cadastro em conflito com outro registro. Atualize e tente novamente.");
  }

  @ExceptionHandler(AccessDeniedException.class)
  ResponseEntity<?> denied(AccessDeniedException error) {
    return message(403, "Acesso negado para o papel desta conta.");
  }

  @ExceptionHandler(AuthenticationException.class)
  ResponseEntity<?> unauthenticated(AuthenticationException error) {
    return message(401, "Autenticação necessária ou token inválido.");
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class,
    IllegalArgumentException.class
  })
  ResponseEntity<?> invalid(Exception error) {
    return message(400, "Requisição inválida.");
  }

  /** Framework errors (404, 405, 415, missing parameter) keep their own HTTP status. */
  @ExceptionHandler({ServletException.class, ErrorResponseException.class})
  ResponseEntity<?> web(Exception error) {
    int status = error instanceof ErrorResponse response ? response.getStatusCode().value() : 400;
    return message(status, status == 404 ? "Recurso não encontrado." : "Requisição inválida.");
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<?> unexpected(Exception error) {
    LOG.warn("Falha inesperada no IAM ({})", error.getClass().getSimpleName());
    return message(503, "Serviço de identidade temporariamente indisponível. Tente novamente.");
  }

  private static ResponseEntity<?> message(int status, String message) {
    return ResponseEntity.status(status).body(Map.of("message", message));
  }
}
