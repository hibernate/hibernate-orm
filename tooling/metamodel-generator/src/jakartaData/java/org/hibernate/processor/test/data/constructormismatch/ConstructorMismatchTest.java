package org.hibernate.processor.test.data.constructormismatch;

import org.hibernate.processor.test.util.CompilationDiagnostics;
import org.hibernate.processor.test.util.CompilationTest;
import org.hibernate.processor.test.util.IgnoreCompilationErrors;
import org.hibernate.processor.test.util.WithClasses;
import org.junit.jupiter.api.Test;

@CompilationTest
class ConstructorMismatchTest {
	@Test
	@WithClasses({ Book.class, BookSummary.class, BookRepository.class })
	@IgnoreCompilationErrors
	void reportsSelectionTypes(CompilationDiagnostics diagnostics) {
		diagnostics.assertSingleError( "return type 'org.hibernate.processor.test.data.constructormismatch.BookSummary'"
				+ " of method has no constructor matching query selection types [java.lang.String, java.lang.Long]" );
	}
}
