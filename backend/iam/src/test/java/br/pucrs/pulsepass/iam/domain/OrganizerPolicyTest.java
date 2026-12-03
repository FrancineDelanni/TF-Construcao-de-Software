package br.pucrs.pulsepass.iam.domain;

import static br.pucrs.pulsepass.iam.domain.OrganizerStatus.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class OrganizerPolicyTest {
  @Test
  void activeOrganizerIsSuspendedAndReactivated() {
    assertEquals(SUSPENDED, OrganizerPolicy.suspend(ACTIVE));
    assertEquals(ACTIVE, OrganizerPolicy.reactivate(SUSPENDED));
  }

  @ParameterizedTest
  @EnumSource(
      value = OrganizerStatus.class,
      names = {"SUSPENDED", "REMOVED"})
  void onlyActiveOrganizerCanBeSuspended(OrganizerStatus status) {
    assertConflict(() -> OrganizerPolicy.suspend(status));
  }

  @ParameterizedTest
  @EnumSource(
      value = OrganizerStatus.class,
      names = {"ACTIVE", "REMOVED"})
  void onlySuspendedOrganizerCanBeReactivated(OrganizerStatus status) {
    assertConflict(() -> OrganizerPolicy.reactivate(status));
  }

  @Test
  void removalIsTerminalAndBlocksEditing() {
    assertEquals(REMOVED, OrganizerPolicy.remove(ACTIVE));
    assertEquals(REMOVED, OrganizerPolicy.remove(SUSPENDED));
    assertConflict(() -> OrganizerPolicy.remove(REMOVED));
    assertConflict(() -> OrganizerPolicy.requireEditable(REMOVED));
    assertDoesNotThrow(() -> OrganizerPolicy.requireEditable(SUSPENDED));
  }

  @Test
  void onlyActiveRegistrationGrantsTheRole() {
    assertTrue(OrganizerPolicy.grantsRole(ACTIVE));
    assertFalse(OrganizerPolicy.grantsRole(SUSPENDED));
    assertFalse(OrganizerPolicy.grantsRole(REMOVED));
  }

  @Test
  void reasonIsTrimmedAndBounded() {
    assertEquals("Fraude confirmada", OrganizerPolicy.reason("  Fraude confirmada "));
    assertEquals(300, OrganizerPolicy.reason("x".repeat(300)).length());
    assertInvalid(() -> OrganizerPolicy.reason("x".repeat(301)));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   ", "\t"})
  void blankReasonIsRejected(String reason) {
    assertInvalid(() -> OrganizerPolicy.reason(reason));
  }

  static void assertConflict(Runnable action) {
    var error = assertThrows(DomainViolation.class, action::run);
    assertEquals(DomainViolation.Kind.CONFLICT, error.kind());
  }

  static void assertInvalid(Runnable action) {
    var error = assertThrows(DomainViolation.class, action::run);
    assertEquals(DomainViolation.Kind.INVALID, error.kind());
  }
}
