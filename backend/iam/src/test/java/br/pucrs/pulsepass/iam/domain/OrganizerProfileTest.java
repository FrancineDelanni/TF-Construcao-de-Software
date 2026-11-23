package br.pucrs.pulsepass.iam.domain;

import static br.pucrs.pulsepass.iam.domain.OrganizerPolicyTest.assertInvalid;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrganizerProfileTest {
  @Test
  void normalizesRegistrationData() {
    var profile =
        OrganizerProfile.of(
            "  Pulse   Produções ", "11.222.333/0001-81", " Contato@Pulse.Example ", " +55 (51) 3000-0000 ");
    assertEquals("Pulse Produções", profile.displayName());
    assertEquals("11222333000181", profile.document());
    assertEquals("contato@pulse.example", profile.contactEmail());
    assertEquals("+55 (51) 3000-0000", profile.phone());
    assertNull(OrganizerProfile.of("Pulse", "529.982.247-25", "a@b.co", "  ").phone());
  }

  @Test
  void rejectsInvalidNameEmailAndPhone() {
    assertInvalid(() -> OrganizerProfile.of("P", "11222333000181", "a@b.co", null));
    assertInvalid(() -> OrganizerProfile.of("x".repeat(121), "11222333000181", "a@b.co", null));
    assertInvalid(() -> OrganizerProfile.of(null, "11222333000181", "a@b.co", null));
    for (String email : new String[] {"sem-arroba", "a@b", "a b@c.com", "a@.com", null})
      assertInvalid(() -> OrganizerProfile.of("Pulse", "11222333000181", email, null));
    assertInvalid(() -> OrganizerProfile.of("Pulse", "11222333000181", "a@b.co", "123"));
    assertInvalid(() -> OrganizerProfile.of("Pulse", "11222333000181", "a@b.co", "51-abc-9999"));
  }

  @Test
  void acceptsValidCpfAndCnpjAndFormatsThem() {
    assertEquals("52998224725", TaxId.normalize("529.982.247-25"));
    assertEquals("11222333000181", TaxId.normalize("11 222 333 0001 81"));
    assertEquals("529.982.247-25", TaxId.format("52998224725"));
    assertEquals("11.222.333/0001-81", TaxId.format("11222333000181"));
    assertEquals("123", TaxId.format("123"));
    assertNull(TaxId.format(null));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "52998224724",
        "11222333000182",
        "11111111111",
        "00000000000000",
        "1234567890",
        "abc.def.ghi-jk",
        ""
      })
  void rejectsWrongCheckDigitsRepeatedDigitsAndLength(String document) {
    assertInvalid(() -> TaxId.normalize(document));
  }

  @Test
  void rejectsMissingDocument() {
    assertInvalid(() -> TaxId.normalize(null));
  }
}
