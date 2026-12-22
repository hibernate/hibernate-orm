package org.hibernate.orm.post;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.hibernate.orm.post.LoggingDiagnostic.Cause;
import org.hibernate.orm.post.LoggingModel.Declaration;
import org.hibernate.orm.post.LoggingModel.Message;
import org.hibernate.orm.post.logging.LoggingFixtures;

import org.jboss.jandex.Index;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.hibernate.internal.log.SubSystemLogging.PROJECT_CODE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Reads compiled fixture declarations through Jandex.
///
/// @author Steve Ebersole
public class LoggingModelReaderTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	public void readsCompiledDeclarations() throws IOException {
		final Map<String, Declaration> declarations = read().getDeclarations().stream()
				.collect( Collectors.toMap( Declaration::getCategory, Function.identity() ) );
		assertEquals( 3, declarations.size() );

		final Declaration group = declarations.get( "org.hibernate.orm.fixture" );
		assertFalse( group.isMessageLogger() );
		assertEquals( "730000-739999", group.getBlock().toString() );
		assertTrue( group.getDirectRanges().isEmpty() );
		assertEquals( "fixtures", group.getArtifact() );

		final Declaration typed = declarations.get( "org.hibernate.orm.fixture.typed" );
		assertEquals( PROJECT_CODE, typed.getProjectCode() );
		assertEquals( "731000-731999", typed.getBlock().toString() );
		assertEquals( "[731001-731099]", typed.getDirectRanges().toString() );
		assertEquals( "A typed category", typed.getDescription() );

		final Map<String, Message> messages = typed.getMessages().stream()
				.collect( Collectors.toMap( Message::getSignature, Function.identity() ) );
		assertEquals( 731001, messages.get( "numbered(String)" ).getId() );
		assertEquals( LoggingModel.INHERIT, messages.get( "numbered(String, String)" ).getId() );
		assertEquals( LoggingModel.NONE, messages.get( "unnumbered()" ).getId() );
		assertNull( messages.get( "omitted()" ).getId() );
		assertFalse( messages.get( "numbered(String)" ).isRetired() );
		assertTrue( messages.get( "retired()" ).isRetired() );
		assertNull( typed.getUsage() );
		assertTrue( typed.getRelated().isEmpty() );

		final Declaration plain = declarations.get( "org.hibernate.orm.fixture.plain" );
		assertNull( plain.getBlock() );
		assertFalse( plain.isMessageLogger() );
		assertEquals( "Enable TRACE", plain.getUsage() );
		assertEquals( List.of( "org.hibernate.orm.fixture.typed" ), plain.getRelated() );
	}

	@Test
	public void omittedIdIsDistinguishedFromExplicitInheritance() throws IOException {
		final List<LoggingDiagnostic> diagnostics = new LoggingValidator().validateAggregate( read() );
		assertEquals( 1, diagnostics.size(), diagnostics::toString );
		assertEquals( Cause.OMITTED_ID, diagnostics.get( 0 ).getCause() );
		assertTrue( diagnostics.get( 0 ).getMessage().startsWith( "omitted()" ) );
	}

	private static LoggingModel read() throws IOException {
		final Index index = Index.of(
				LoggingFixtures.Group.class,
				LoggingFixtures.Typed.class,
				LoggingFixtures.Plain.class
		);
		return LoggingModelReader.read( index, (type) -> "fixtures" );
	}
}
