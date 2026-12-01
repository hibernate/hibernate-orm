package org.hibernate.processor.test.embeddable.mappedby;

import org.hibernate.processor.test.util.CompilationDiagnostics;
import org.hibernate.processor.test.util.CompilationTest;
import org.hibernate.processor.test.util.IgnoreCompilationErrors;
import org.hibernate.processor.test.util.TestForIssue;
import org.hibernate.processor.test.util.WithClasses;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

@CompilationTest
@TestForIssue(jiraKey = "HHH-18240")
class EmbeddedMappedByTest {
	@Test
	@WithClasses(ValidMapping.class)
	void validAssociation(CompilationDiagnostics diagnostics) {
		assertTrue( diagnostics.warningMessages().stream()
				.noneMatch( message -> message.contains( "member 'primary'" ) ),
				() -> diagnostics.warningMessages().toString() );
	}

	@Test
	@WithClasses(InvalidMapping.class)
	@IgnoreCompilationErrors
	void invalidAssociations(CompilationDiagnostics diagnostics) {
		diagnostics.assertError( "no matching member in 'Secondary'" );
		assertTrue( diagnostics.warningMessages().stream()
				.anyMatch( message -> message.contains( "is not annotated '@ManyToOne'" ) ),
				() -> diagnostics.warningMessages().toString() );
	}
}
