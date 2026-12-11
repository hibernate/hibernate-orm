package org.hibernate.processor.test.duplicateattribute;

import org.hibernate.processor.HibernateProcessor;
import org.hibernate.processor.test.util.TestUtil;
import org.hibernate.processor.test.util.TestForIssue;
import org.junit.jupiter.api.Test;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The processor warns about, but never rejects, an entity which declares a
/// persistent attribute with the name of one it inherits. Hibernate itself
/// rejects such a mapping when it bootstraps.
///
/// @author Steve Ebersole
class DuplicateAttributeWarningTest {

	@Test
	@TestForIssue(jiraKey = "HHH-21416")
	void redeclaredFieldIsWarnedAbout() throws Exception {
		final var diagnostics = process( FieldBase.class, FieldEntity.class );
		final var warnings = duplicateWarnings( diagnostics );
		assertEquals( 1, warnings.size(), diagnostics.toString() );
		assertTrue( warnings.get( 0 ).contains( "'name'" ), warnings.get( 0 ) );
		assertTrue( warnings.get( 0 ).contains( FieldBase.class.getName() ), warnings.get( 0 ) );
	}

	@Test
	@TestForIssue(jiraKey = "HHH-21416")
	void overriddenAccessorIsNotWarnedAbout() throws Exception {
		final var diagnostics = process( PropertyBase.class, PropertyEntity.class );
		assertTrue( duplicateWarnings( diagnostics ).isEmpty(), diagnostics.toString() );
		assertGenerated( PropertyEntity.class, "name" );
	}

	@Test
	@TestForIssue(jiraKey = "HHH-21416")
	void propertyOverInheritedFieldIsWarnedAbout() throws Exception {
		final var diagnostics = process( FieldBase.class, PropertyOverFieldEntity.class );
		final var warnings = duplicateWarnings( diagnostics );
		assertEquals( 1, warnings.size(), diagnostics.toString() );
		assertTrue( warnings.get( 0 ).contains( "'name'" ), warnings.get( 0 ) );
	}

	@Test
	@TestForIssue(jiraKey = "HHH-21416")
	void overriddenAccessorWithBackingFieldIsNotWarnedAbout() throws Exception {
		final var diagnostics = process( PropertyBase.class, BackedPropertyEntity.class );
		assertTrue( duplicateWarnings( diagnostics ).isEmpty(), diagnostics.toString() );
		assertGenerated( BackedPropertyEntity.class, "name" );
	}

	private static void assertGenerated(Class<?> type, String attributeName) throws Exception {
		final File generated = new File(
				TestUtil.getOutBaseDir( DuplicateAttributeWarningTest.class ),
				type.getName().replace( '.', File.separatorChar ) + "_.java"
		);
		assertTrue( generated.exists(), generated.getAbsolutePath() );
		final String source = Files.readString( generated.toPath() );
		assertTrue( source.contains( " " + attributeName + ";" ), source );
	}

	private static List<String> duplicateWarnings(List<Diagnostic<? extends JavaFileObject>> diagnostics) {
		final List<String> warnings = new ArrayList<>();
		for ( var diagnostic : diagnostics ) {
			final String message = diagnostic.getMessage( Locale.ROOT );
			if ( message.contains( "two persistent attributes" ) ) {
				assertEquals( Diagnostic.Kind.WARNING, diagnostic.getKind() );
				warnings.add( message );
			}
		}
		return warnings;
	}

	private static List<Diagnostic<? extends JavaFileObject>> process(Class<?>... classes) throws Exception {
		final var compiler = ToolProvider.getSystemJavaCompiler();
		final var diagnostics = new DiagnosticCollector<JavaFileObject>();
		try ( var fileManager = compiler.getStandardFileManager( diagnostics, Locale.ROOT, StandardCharsets.UTF_8 ) ) {
			final List<File> sources = new ArrayList<>();
			for ( var type : classes ) {
				sources.add( TestUtil.getSourceFile( type ) );
			}
			final var options = List.of(
					"-d", TestUtil.getOutBaseDir( DuplicateAttributeWarningTest.class ).getAbsolutePath(),
					"-processor", HibernateProcessor.class.getName()
			);
			final boolean successful = compiler.getTask(
					null,
					fileManager,
					diagnostics,
					options,
					null,
					fileManager.getJavaFileObjectsFromFiles( sources )
			).call();
			// a warning must never fail the build
			assertTrue( successful, diagnostics.getDiagnostics().toString() );
		}
		return diagnostics.getDiagnostics();
	}
}
