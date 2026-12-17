package org.hibernate.processor.test.data.optionalfinder;

import org.hibernate.processor.test.util.CompilationDiagnostics;
import org.hibernate.processor.test.util.CompilationTest;
import org.hibernate.processor.test.util.TestForIssue;
import org.hibernate.processor.test.util.WithClasses;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

@CompilationTest
@TestForIssue(jiraKey = "HHH-21294")
class OptionalFinderTest {
	@Test
	@WithClasses({ Book.class, Library.class })
	void noUncheckedConversions(CompilationDiagnostics diagnostics) {
		assertTrue( diagnostics.warningMessages().stream()
				.noneMatch( message -> message.contains( "unchecked" ) ),
				() -> diagnostics.warningMessages().toString() );
	}
}
