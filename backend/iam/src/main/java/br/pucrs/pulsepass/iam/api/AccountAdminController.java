package br.pucrs.pulsepass.iam.api;

import br.pucrs.pulsepass.iam.application.AccountService;
import br.pucrs.pulsepass.iam.application.AccountService.AccountView;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** US-41: account search, block and unblock (Admin only). */
@RestController
@RequestMapping("/api/iam/admin/accounts")
public class AccountAdminController {
  private final AccountService accounts;

  AccountAdminController(AccountService accounts) {
    this.accounts = accounts;
  }

  @GetMapping
  public List<AccountView> search(
      @RequestParam(defaultValue = "") String search,
      @RequestParam(defaultValue = "0") int first,
      @RequestParam(defaultValue = "20") int max) {
    return accounts.search(search, first, max);
  }

  @PostMapping("/{subjectId}/block")
  public AccountView block(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable String subjectId,
      @RequestBody OrganizerAdminController.ReasonRequest body,
      HttpServletRequest request) {
    return accounts.block(Requests.actor(jwt), Requests.origin(request), subjectId, body.reason());
  }

  @PostMapping("/{subjectId}/unblock")
  public AccountView unblock(
      @AuthenticationPrincipal Jwt jwt, @PathVariable String subjectId, HttpServletRequest request) {
    return accounts.unblock(Requests.actor(jwt), Requests.origin(request), subjectId);
  }
}
