package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.DiagramTypeId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DiagramSubjectTest {
  private Profiles.Loaded subject(String subject, String extra) {
    return compile(
        new Pkg("com.example.subject")
            .model()
            .file(
                "stereotypes/model.json",
                "{'id':'Model','label':'Model','contains':[{'role':'subjects','targets':['Subject']}]}")
            .file(
                "stereotypes/subject.json",
                "{'id':'Subject','label':'Subject','properties':[{'key':'name','label':'Name','type':'text'}]}")
            .file(
                "notation/subject.json",
                "{'id':'Subject.frame','for':'Subject','kind':'node','shape':'frame'}")
            .file(
                "diagrams/d.json",
                "{'id':'D','label':'D','owners':['Model','Subject'],'presentations':['Subject.frame'],'subject':"
                    + subject
                    + extra
                    + "}")
            .build());
  }

  @Test
  void resolvesSubjectReferencesAndExposesTheContract() {
    var result =
        subject(
            "{'stereotype':'Subject','presentation':'Subject.frame','nameProperty':'name'}", "");
    assertTrue(result.ok(), result.problems().toString());
    var subject =
        result
            .environment()
            .diagramType(new DiagramTypeId("com.example.subject", "D"))
            .orElseThrow()
            .subject();
    assertEquals(sid("com.example.subject:Subject"), subject.stereotype());
    assertEquals("com.example.subject:Subject.frame", subject.presentation());
    assertEquals("name", subject.nameProperty());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{'stereotype':'Missing','presentation':'Subject.frame','nameProperty':'name'}",
        "{'stereotype':'Subject','presentation':'Missing.frame','nameProperty':'name'}",
        "{'stereotype':'Subject','presentation':'Subject.frame','nameProperty':'missing'}",
        "{'stereotype':'Model','presentation':'Subject.frame','nameProperty':'name'}",
        "{'stereotype':'Subject','presentation':'Subject.frame'}"
      })
  void rejectsInvalidSubjects(String definition) {
    var result = subject(definition, "");
    assertFalse(result.ok());
    assertTrue(
        result.problems().stream().anyMatch(p -> p.path().contains("/subject")),
        result.problems().toString());
  }

  @Test
  void theSubjectSuppliesTheOnlyOuterFrame() {
    var result =
        subject(
            "{'stereotype':'Subject','presentation':'Subject.frame','nameProperty':'name'}",
            ",'frame':{'kind':'sd'}");
    assertFalse(result.ok());
  }
}
