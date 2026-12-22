package org.hibernate.orm.post;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.hibernate.orm.post.LoggingDiagnostic.Cause;
import org.hibernate.orm.post.LoggingModel.Declaration;
import org.hibernate.orm.post.LoggingModel.Message;
import org.hibernate.orm.post.LoggingModel.Range;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Generation of the logging reference and its allocation table.
///
/// @author Steve Ebersole
public class LoggingReferenceTests {
	private static final String BASE = "org.hibernate.orm.";

	private static final String INVESTIGATIONS = String.join(
			"\n",
			"[[investigations]]",
			"== Investigations",
			"",
			"See <<flush>> in general.",
			"",
			"[[question-flush]]",
			"=== Why did Hibernate flush?",
			"",
			"Enable <<flush,`org.hibernate.orm.flush`>>, then <<flush_queue_graph>> and <<SQL>>.",
			"",
			"[[question-other]]",
			"=== Another question",
			"",
			"Enable <<flush_queue_graph>>. See also <<question-flush>>.",
			""
	);

	@Test
	public void anchorsPreserveThePublishedScheme() {
		assertEquals( "flush_queue", LoggingReference.anchor( BASE + "flush.queue" ) );
		assertEquals( "session_metrics", LoggingReference.anchor( "org.hibernate.session.metrics" ) );
		assertEquals( "SQL", LoggingReference.anchor( "org.hibernate.SQL" ) );
	}

	@Test
	public void indexNestsCategoriesAndAddsUndeclaredParents() {
		final String index = reference().renderIndex();
		assertEquals(
				List.of(
						"* <<SQL,`org.hibernate.SQL`>> - pass:c[Statements]",
						"* <<dialect,`org.hibernate.orm.dialect`>> - pass:c[Dialects]",
						"* <<flush,`org.hibernate.orm.flush`>> - pass:c[Flush [all\\] of it]",
						"** <<flush_queue,`org.hibernate.orm.flush.queue`>>",
						"*** <<flush_queue_graph,`org.hibernate.orm.flush.queue.graph`>> - pass:c[Graph queue]"
				),
				index.lines().collect( Collectors.toList() )
		);
	}

	@Test
	public void entryLinksParentChildrenRelatedAndInvestigations() {
		final String entry = entry( reference().renderEntries(), "flush_queue_graph" );
		assertTrue( entry.contains( "=== `org.hibernate.orm.flush.queue.graph`" ), entry );
		assertTrue( entry.contains( "Usage:: pass:c[Enable TRACE]" ), entry );
		assertTrue( entry.contains( "Parent:: <<flush_queue,`org.hibernate.orm.flush.queue`>>" ), entry );
		assertTrue( entry.contains( "Related:: <<SQL,`org.hibernate.SQL`>>" ), entry );
		assertTrue( entry.contains( "Declared by:: `hibernate-core`" ), entry );
		assertTrue(
				entry.contains( "Investigations:: <<question-flush,Why did Hibernate flush?>>; <<question-other,Another question>>" ),
				entry
		);
		// allocation data stays out of the published reference
		assertFalse( entry.contains( "762001" ), entry );
		assertFalse( entry.contains( "scheduled" ), entry );
	}

	@Test
	public void linkOutsideAnInvestigationIsNotAnInvestigation() {
		final String entries = reference().renderEntries();
		assertTrue( entry( entries, "flush" ).contains( "Investigations:: <<question-flush,Why did Hibernate flush?>>\n" ) );
		assertFalse( entry( entries, "dialect" ).contains( "Investigations::" ) );
	}

	@Test
	public void undeclaredParentListsItsChildren() {
		final String entry = entry( reference().renderEntries(), "flush_queue" );
		assertTrue( entry.contains( "As a filter it covers the categories beneath it." ), entry );
		assertTrue( entry.contains( "* <<flush_queue_graph,`org.hibernate.orm.flush.queue.graph`>> - pass:c[Graph queue]" ), entry );
		assertTrue( entry.contains( "Parent:: <<flush,`org.hibernate.orm.flush`>>" ), entry );
		assertFalse( entry.contains( "Declared by::" ), entry );
	}

	@Test
	public void sharedCategoryUsesTheBlockOwnerAndAttributesOtherGuidance() {
		final String entry = entry( reference().renderEntries(), "dialect" );
		assertTrue( entry.contains( "pass:c[Dialects]" ), entry );
		assertFalse( entry.contains( "Community dialects" ), entry );
		assertTrue( entry.contains( "Usage in `hibernate-community-dialects`:: pass:c[Community guidance]" ), entry );
		assertTrue( entry.contains( "Declared by:: `hibernate-community-dialects`, `hibernate-core`" ), entry );
	}

	@Test
	public void allocationCountsActiveAndRetiredIdsOnce() {
		final String allocation = reference().renderAllocation();
		assertTrue(
				allocation.contains(
						"|`org.hibernate.orm.flush.queue.graph`\n|ORM762000 - ORM762999\n|ORM762001 - ORM762099\n"
								+ "|`GraphLogging` (`hibernate-core`)\n|1\n|1\n"
				),
				allocation
		);
		// a holder reserves a block and declares no ids
		assertTrue(
				allocation.contains( "|`org.hibernate.orm.flush`\n|ORM760000 - ORM769999\n|\n|`FlushLogging` (`hibernate-core`)\n|\n|\n" ),
				allocation
		);
		// the second contributor to a shared category has a direct range and no block
		assertTrue(
				allocation.contains( "|`org.hibernate.orm.dialect`\n|\n|ORM410101 - ORM410199\n|`CommunityLogging` (`hibernate-community-dialects`)\n|0\n|0\n" ),
				allocation
		);
		assertFalse( allocation.contains( "org.hibernate.SQL" ), allocation );
		assertTrue( allocation.indexOf( "orm.dialect" ) < allocation.indexOf( "orm.flush" ), allocation );
	}

	@Test
	public void outputDoesNotDependOnInputOrder() {
		final List<Declaration> reversed = new ArrayList<>( model().getDeclarations() );
		Collections.reverse( reversed );
		final LoggingReference other = new LoggingReference(
				new LoggingModel( reversed ),
				Map.of( "investigations.adoc", INVESTIGATIONS )
		);
		assertEquals( reference().renderIndex(), other.renderIndex() );
		assertEquals( reference().renderEntries(), other.renderEntries() );
		assertEquals( reference().renderAllocation(), other.renderAllocation() );
	}

	@Test
	public void validReferenceHasNoDiagnostics() {
		assertTrue( reference().getDiagnostics().isEmpty(), () -> reference().getDiagnostics().toString() );
	}

	@Test
	public void brokenLinkIsRejected() {
		final LoggingReference reference = new LoggingReference(
				model(),
				Map.of( "investigations.adoc", INVESTIGATIONS + "\nSee <<flush_entity>> and xref:question-missing[there].\n" )
		);
		assertEquals(
				List.of( Cause.BROKEN_LINK, Cause.BROKEN_LINK ),
				reference.getDiagnostics().stream().map( LoggingDiagnostic::getCause ).collect( Collectors.toList() )
		);
	}

	@Test
	public void duplicateAnchorIsRejected() {
		final LoggingReference repeated = new LoggingReference(
				model(),
				Map.of( "investigations.adoc", INVESTIGATIONS, "index.adoc", "[[question-flush]]\n== Again\n" )
		);
		assertEquals( 1, repeated.getDiagnostics().size(), () -> repeated.getDiagnostics().toString() );
		assertEquals( Cause.DUPLICATE_ANCHOR, repeated.getDiagnostics().get( 0 ).getCause() );

		// an authored anchor may not take the anchor of a category either
		final LoggingReference shadowing = new LoggingReference(
				model(),
				Map.of( "index.adoc", "[[flush]]\n== Flushing\n" )
		);
		assertEquals( 1, shadowing.getDiagnostics().size(), () -> shadowing.getDiagnostics().toString() );
		assertEquals( Cause.DUPLICATE_ANCHOR, shadowing.getDiagnostics().get( 0 ).getCause() );
	}

	private static LoggingReference reference() {
		return new LoggingReference( model(), Map.of( "investigations.adoc", INVESTIGATIONS ) );
	}

	private static LoggingModel model() {
		return new LoggingModel( List.of(
				new Declaration(
						"hibernate-core",
						"org.hibernate.GraphLogging",
						BASE + "flush.queue.graph",
						"Graph queue",
						"ORM",
						new Range( 762000, 762999 ),
						List.of( new Range( 762001, 762099 ) ),
						List.of(
								new Message( "scheduled", "scheduled(String)", 762001 ),
								new Message( "scheduled", "scheduled(String, String)", LoggingModel.INHERIT ),
								new Message( "traced", "traced()", LoggingModel.NONE ),
								new Message( "gone", "gone()", 762002, true )
						),
						"Enable TRACE",
						List.of( "org.hibernate.SQL" )
				),
				new Declaration(
						"hibernate-core",
						"org.hibernate.FlushLogging",
						BASE + "flush",
						"Flush [all] of it",
						null,
						new Range( 760000, 769999 ),
						List.of(),
						List.of()
				),
				new Declaration(
						"hibernate-core", "org.hibernate.SqlLogging", "org.hibernate.SQL", "Statements", null, null, List.of(), List.of()
				),
				new Declaration(
						"hibernate-core",
						"org.hibernate.DialectLogging",
						BASE + "dialect",
						"Dialects",
						"ORM",
						new Range( 410000, 410999 ),
						List.of( new Range( 410001, 410099 ) ),
						List.of( new Message( "used", "used()", 410001 ) )
				),
				new Declaration(
						"hibernate-community-dialects",
						"org.hibernate.CommunityLogging",
						BASE + "dialect",
						"Community dialects",
						"ORM",
						null,
						List.of( new Range( 410101, 410199 ) ),
						List.of(),
						"Community guidance",
						List.of()
				)
		) );
	}

	private static String entry(String entries, String anchor) {
		final int start = entries.indexOf( "[[" + anchor + "]]\n" );
		assertTrue( start >= 0, () -> "No entry " + anchor + " in " + entries );
		final int end = entries.indexOf( "\n[[", start + 1 );
		return end < 0 ? entries.substring( start ) : entries.substring( start, end + 1 );
	}
}
