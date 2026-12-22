package org.hibernate.orm.post;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.hibernate.orm.post.LoggingModel.Declaration;
import org.hibernate.orm.post.LoggingModel.Message;
import org.hibernate.orm.post.LoggingModel.Range;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Round trip of the recorded module model.
///
/// @author Steve Ebersole
public class LoggingModelFileTests {
	@Test
	public void roundTripPreservesDeclarations(@TempDir Path directory) throws IOException {
		final Declaration typed = new Declaration(
				"hibernate-core",
				"org.hibernate.FixtureLogging",
				"org.hibernate.orm.fixture",
				"Tabs\tand\nlines \\ kept",
				"ORM",
				new Range( 731000, 731999 ),
				List.of( new Range( 731001, 731099 ), new Range( 731101, 731199 ) ),
				List.of(
						new Message( "numbered", "numbered(String)", 731001 ),
						new Message( "inherited", "inherited(String, String)", LoggingModel.INHERIT ),
						new Message( "omitted", "omitted()", null ),
						new Message( "retired", "retired()", 731002, true )
				),
				"Enable\tTRACE",
				List.of( "org.hibernate.orm.plain", "org.hibernate.SQL" )
		);
		final Declaration plain = new Declaration(
				"hibernate-core", "org.hibernate.PlainLogging", "org.hibernate.orm.plain", "-", null, null, List.of(), List.of()
		);
		final Declaration bare = new Declaration(
				"hibernate-core", "org.hibernate.Bare", null, null, "HHH", null, List.of(), List.of()
		);

		final File file = directory.resolve( "nested/logging-model.txt" ).toFile();
		LoggingModelFile.write( new LoggingModel( List.of( typed, plain, bare ) ), file );
		final List<Declaration> read = LoggingModelFile.read( file ).getDeclarations();

		assertEquals( 3, read.size() );
		final Declaration readTyped = read.get( 0 );
		assertEquals( "hibernate-core", readTyped.getArtifact() );
		assertEquals( "org.hibernate.FixtureLogging", readTyped.getTypeName() );
		assertEquals( "org.hibernate.orm.fixture", readTyped.getCategory() );
		assertEquals( "Tabs\tand\nlines \\ kept", readTyped.getDescription() );
		assertEquals( "ORM", readTyped.getProjectCode() );
		assertEquals( "731000-731999", readTyped.getBlock().toString() );
		assertEquals( "[731001-731099, 731101-731199]", readTyped.getDirectRanges().toString() );
		assertEquals( 4, readTyped.getMessages().size() );
		assertFalse( readTyped.getMessages().get( 0 ).isRetired() );
		assertTrue( readTyped.getMessages().get( 3 ).isRetired() );
		assertEquals( "Enable\tTRACE", readTyped.getUsage() );
		assertEquals( List.of( "org.hibernate.orm.plain", "org.hibernate.SQL" ), readTyped.getRelated() );
		assertEquals( 731001, readTyped.getMessages().get( 0 ).getId() );
		assertEquals( "inherited(String, String)", readTyped.getMessages().get( 1 ).getSignature() );
		assertEquals( LoggingModel.INHERIT, readTyped.getMessages().get( 1 ).getId() );
		assertNull( readTyped.getMessages().get( 2 ).getId() );

		final Declaration readPlain = read.get( 1 );
		assertEquals( "-", readPlain.getDescription() );
		assertFalse( readPlain.isMessageLogger() );
		assertNull( readPlain.getBlock() );
		assertNull( readPlain.getUsage() );
		assertTrue( readPlain.getRelated().isEmpty() );

		final Declaration readBare = read.get( 2 );
		assertNull( readBare.getCategory() );
		assertNull( readBare.getDescription() );
		assertTrue( readBare.isMessageLogger() );
	}

	@Test
	public void emptyModelRoundTrips(@TempDir Path directory) throws IOException {
		final File file = directory.resolve( "logging-model.txt" ).toFile();
		LoggingModelFile.write( new LoggingModel( List.of() ), file );
		assertTrue( file.exists() );
		assertTrue( LoggingModelFile.read( file ).isEmpty() );
	}
}
