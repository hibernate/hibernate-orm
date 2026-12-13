package org.hibernate.temporal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.hibernate.annotations.Bag;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.Temporal;
import org.hibernate.engine.spi.SessionImplementor;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// The history table of a collection table is written when the transaction
/// completes: the rows which were deleted or rewritten are ended, and the rows
/// of the collection table which the history table lacks are copied to it. So
/// a changeset leaves at most one revision of a row, however many times the
/// session was flushed, and a row which was inserted and then deleted in one
/// changeset leaves none.
@JiraKey("HHH-21285")
@JiraKey("HHH-21300")
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
		@Setting(name = CHANGESET_ID_SUPPLIER, value = TemporalCollectionHistoryCopyTest.SUPPLIER)
})
@DomainModel(annotatedClasses = {
		TemporalCollectionHistoryCopyTest.Doc.class,
		TemporalCollectionHistoryCopyTest.Label.class
})
@SessionFactory(useCollectingStatementObserver = true)
class TemporalCollectionHistoryCopyTest {
	static final String SUPPLIER = "org.hibernate.temporal.TemporalInsertUpdateOrderingTest$Changesets";

	@Entity(name = "TchDoc")
	@Table(name = "tch_doc")
	@Temporal
	static class Doc {
		@Id int id = 1;
		String name = "doc";

		@ElementCollection
		@CollectionTable(name = "tch_tags", joinColumns = @JoinColumn(name = "doc_id"))
		@Column(name = "tag")
		Set<String> tags = new HashSet<>();

		@ElementCollection
		@CollectionTable(name = "tch_steps", joinColumns = @JoinColumn(name = "doc_id"))
		@OrderColumn(name = "pos")
		@Column(name = "step_name")
		List<String> steps = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "tch_props", joinColumns = @JoinColumn(name = "doc_id"))
		@MapKeyColumn(name = "prop")
		@Column(name = "val")
		Map<String, String> props = new HashMap<>();

		@ElementCollection
		@Bag
		@CollectionTable(name = "tch_items", joinColumns = @JoinColumn(name = "doc_id"))
		@Column(name = "item")
		List<String> items = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "tch_notes", joinColumns = @JoinColumn(name = "doc_id"))
		@Column(name = "note")
		@SQLRestriction("note <> 'hidden'")
		Set<String> notes = new HashSet<>();

		@ManyToMany
		@JoinTable(name = "tch_doc_labels",
				joinColumns = @JoinColumn(name = "doc_id"),
				inverseJoinColumns = @JoinColumn(name = "label_id"))
		Set<Label> labels = new HashSet<>();

		static Doc create() {
			final Doc doc = new Doc();
			doc.tags.add( "x" );
			doc.steps.add( "s0" );
			doc.steps.add( "s1" );
			doc.props.put( "p", "1" );
			doc.items.add( "i" );
			return doc;
		}
	}

	@Entity(name = "TchLabel")
	@Table(name = "tch_label")
	static class Label {
		@Id int id;

		Label() {
		}

		Label(int id) {
			this.id = id;
		}
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void copySeveralOwnersAndTheirTags(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 2 );
			for ( int i = 1; i <= 5; i++ ) {
				final var doc = new Doc();
				doc.id = i;
				doc.tags.add( "x" + i );
				doc.tags.add( "y" + i );
				session.persist( doc );
			}
			session.flush();
			observer.clear();
		} );
		for ( var table : List.of( "tch_doc_history", "tch_tags_history" ) ) {
			observer.assertStatements().filteredOn( entry -> entry.batchPosition() <= 1
					&& entry.sql().toLowerCase( Locale.ROOT ).startsWith( "insert into " + table ) )
					.hasSize( 3 );
		}
		assertEquals(
				List.of( "x1", "x2", "x3", "x4", "x5", "y1", "y2", "y3", "y4", "y5" ),
				history( scope, "tch_tags", "tag" )
		);
	}

	@Test
	void historyIsWrittenWhenTheTransactionCompletes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( Doc.create() );
			session.flush();
			for ( String table : List.of( "tch_tags", "tch_steps", "tch_props", "tch_items" ) ) {
				assertEquals( 0L, session.createNativeQuery( "select count(*) from " + table + "_history", Long.class )
						.getSingleResult() );
			}
		} );
		assertEquals( List.of( "x" ), history( scope, "tch_tags", "tag" ) );
		assertEquals( List.of( "0:s0", "1:s1" ), history( scope, "tch_steps", "pos", "step_name" ) );
		assertEquals( List.of( "p:1" ), history( scope, "tch_props", "prop", "val" ) );
		assertEquals( List.of( "i" ), history( scope, "tch_items", "item" ) );
	}

	@Test
	void rowInsertedAndDeletedInOneChangeset(SessionFactoryScope scope) {
		change( scope, session -> session.persist( Doc.create() ) );
		change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.tags.add( "y" );
			doc.steps.add( "s2" );
			doc.props.put( "q", "2" );
			session.flush();
			doc.tags.remove( "y" );
			doc.steps.remove( 2 );
			doc.props.remove( "q" );
		} );
		assertEquals( List.of( "x" ), history( scope, "tch_tags", "tag" ) );
		assertEquals( List.of( "0:s0", "1:s1" ), history( scope, "tch_steps", "pos", "step_name" ) );
		assertEquals( List.of( "p:1" ), history( scope, "tch_props", "prop", "val" ) );
	}

	@Test
	void rowDeletedAndInsertedAgainInOneChangeset(SessionFactoryScope scope) {
		change( scope, session -> session.persist( Doc.create() ) );
		change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.tags.remove( "x" );
			doc.steps.remove( 1 );
			doc.props.remove( "p" );
			session.flush();
			doc.tags.add( "x" );
			doc.steps.add( "s1" );
			doc.props.put( "p", "1" );
		} );
		// a row which is deleted and inserted again is a new revision of the row
		assertEquals( List.of( "(x)", "x" ), history( scope, "tch_tags", "tag" ) );
		assertEquals( List.of( "(1:s1)", "0:s0", "1:s1" ), history( scope, "tch_steps", "pos", "step_name" ) );
		assertEquals( List.of( "(p:1)", "p:1" ), history( scope, "tch_props", "prop", "val" ) );
	}

	@Test
	void rowRewritten(SessionFactoryScope scope) {
		change( scope, session -> session.persist( Doc.create() ) );
		change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.steps.set( 0, "S0" );
			doc.props.put( "p", "one" );
			session.flush();
			doc.steps.set( 0, "first" );
			doc.props.put( "p", "uno" );
		} );
		assertEquals( List.of( "(0:s0)", "1:s1", "0:first" ), history( scope, "tch_steps", "pos", "step_name" ) );
		assertEquals( List.of( "(p:1)", "p:uno" ), history( scope, "tch_props", "prop", "val" ) );
	}

	@Test
	void listShifted(SessionFactoryScope scope) {
		change( scope, session -> session.persist( Doc.create() ) );
		change( scope, session -> session.find( Doc.class, 1 ).steps.add( 0, "first" ) );
		assertEquals( List.of( "(0:s0)", "(1:s1)", "0:first", "1:s0", "2:s1" ),
				history( scope, "tch_steps", "pos", "step_name" ) );
		change( scope, session -> session.find( Doc.class, 1 ).steps.remove( 0 ) );
		assertEquals( List.of( "(0:s0)", "(1:s1)", "(0:first)", "(1:s0)", "(2:s1)", "0:s0", "1:s1" ),
				history( scope, "tch_steps", "pos", "step_name" ) );
	}

	@Test
	void bagWithDuplicateElements(SessionFactoryScope scope) {
		change( scope, session -> {
			final Doc doc = Doc.create();
			doc.items.add( "i" );
			session.persist( doc );
		} );
		assertEquals( List.of( "i", "i" ), history( scope, "tch_items", "item" ) );
		// a bag is recreated, since its rows cannot be told apart
		change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.items.add( "j" );
			session.flush();
			doc.items.remove( "j" );
			doc.items.add( "i" );
		} );
		assertEquals( List.of( "(i)", "(i)", "i", "i", "i" ), history( scope, "tch_items", "item" ) );
	}

	@Test
	void collectionReplaced(SessionFactoryScope scope) {
		change( scope, session -> session.persist( Doc.create() ) );
		change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.tags = new HashSet<>( Set.of( "x", "w" ) );
			doc.steps = new ArrayList<>( List.of( "only" ) );
		} );
		assertEquals( List.of( "(x)", "w", "x" ), history( scope, "tch_tags", "tag" ) );
		assertEquals( List.of( "(0:s0)", "(1:s1)", "0:only" ), history( scope, "tch_steps", "pos", "step_name" ) );
	}

	@Test
	void ownerRemoved(SessionFactoryScope scope) {
		change( scope, session -> session.persist( Doc.create() ) );
		change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.tags.add( "y" );
			session.flush();
			session.remove( doc );
		} );
		assertEquals( List.of( "(x)" ), history( scope, "tch_tags", "tag" ) );
		assertEquals( List.of( "(0:s0)", "(1:s1)" ), history( scope, "tch_steps", "pos", "step_name" ) );
		assertEquals( List.of( "(p:1)" ), history( scope, "tch_props", "prop", "val" ) );
		assertEquals( List.of( "(i)" ), history( scope, "tch_items", "item" ) );
	}

	@Test
	void manyToMany(SessionFactoryScope scope) {
		change( scope, session -> {
			final Label one = new Label( 1 );
			session.persist( one );
			session.persist( new Label( 2 ) );
			session.persist( new Label( 3 ) );
			final Doc doc = Doc.create();
			doc.labels.add( one );
			session.persist( doc );
		} );
		assertEquals( List.of( "1" ), history( scope, "tch_doc_labels", "label_id" ) );
		change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.labels.add( session.getReference( Label.class, 2 ) );
			doc.labels.add( session.getReference( Label.class, 3 ) );
			session.flush();
			doc.labels.remove( session.getReference( Label.class, 1 ) );
			doc.labels.remove( session.getReference( Label.class, 3 ) );
		} );
		assertEquals( List.of( "(1)", "2" ), history( scope, "tch_doc_labels", "label_id" ) );
	}

	@Test
	void restrictedCollection(SessionFactoryScope scope) {
		change( scope, session -> {
			final Doc doc = Doc.create();
			doc.notes.add( "n" );
			session.persist( doc );
		} );
		// a row of the collection table which does not belong to the collection
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"insert into tch_notes (doc_id, note) values (1, 'hidden')" ).executeUpdate() );
		change( scope, session -> session.find( Doc.class, 1 ).notes.add( "m" ) );
		assertEquals( List.of( "n", "m" ), history( scope, "tch_notes", "note" ) );
	}

	@Test
	void historicalRead(SessionFactoryScope scope) {
		final Object created = change( scope, session -> session.persist( Doc.create() ) );
		final Object changed = change( scope, session -> {
			final Doc doc = session.find( Doc.class, 1 );
			doc.tags.add( "y" );
			doc.steps.set( 1, "S1" );
			doc.props.put( "q", "2" );
			doc.items.add( "j" );
			session.flush();
			doc.tags.remove( "x" );
			doc.props.remove( "p" );
		} );
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( created ).openSession() ) {
			final Doc doc = session.find( Doc.class, 1 );
			assertEquals( Set.of( "x" ), doc.tags );
			assertEquals( List.of( "s0", "s1" ), doc.steps );
			assertEquals( Map.of( "p", "1" ), doc.props );
			assertEquals( List.of( "i" ), doc.items );
		}
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( changed ).openSession() ) {
			final Doc doc = session.find( Doc.class, 1 );
			assertEquals( Set.of( "y" ), doc.tags );
			assertEquals( List.of( "s0", "S1" ), doc.steps );
			assertEquals( Map.of( "q", "2" ), doc.props );
			assertEquals( List.of( "i", "j" ), doc.items.stream().sorted().toList() );
		}
	}

	@Test
	void statelessSession(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> session.insert( Doc.create() ) );
		assertEquals( List.of( "x" ), history( scope, "tch_tags", "tag" ) );
		scope.inStatelessTransaction( session -> {
			final Doc doc = Doc.create();
			doc.tags = new HashSet<>( Set.of( "y" ) );
			session.update( doc );
		} );
		assertEquals( List.of( "(x)", "y" ), history( scope, "tch_tags", "tag" ) );
		scope.inStatelessTransaction( session -> session.delete( Doc.create() ) );
		assertEquals( List.of( "(x)", "(y)" ), history( scope, "tch_tags", "tag" ) );
	}

	private static Object change(SessionFactoryScope scope, Consumer<SessionImplementor> work) {
		return scope.fromTransaction( session -> {
			work.accept( session );
			return session.getCurrentChangesetIdentifier();
		} );
	}

	/// The rows of the history table of the given collection table, in the
	/// order they were opened. A row which has been ended is in parentheses.
	private static List<String> history(SessionFactoryScope scope, String table, String... columns) {
		final String sql = "select " + String.join( ", ", columns ) + ", effective, superseded from " + table + "_history";
		record Row(String text, int effective) {
		}
		final List<Row> rows = new ArrayList<>();
		scope.inSession( session -> {
			for ( Object[] values : session.createNativeQuery( sql, Object[].class ).getResultList() ) {
				final StringBuilder text = new StringBuilder();
				for ( int i = 0; i < columns.length; i++ ) {
					if ( i > 0 ) {
						text.append( ':' );
					}
					text.append( values[i] instanceof Number number ? String.valueOf( number.intValue() ) : values[i] );
				}
				final boolean open = values[columns.length + 1] == null;
				rows.add( new Row( open ? text.toString() : "(" + text + ")",
						( (Number) values[columns.length] ).intValue() ) );
			}
		} );
		rows.sort( Comparator.comparingInt( Row::effective ).thenComparing( Row::text ) );
		return rows.stream().map( Row::text ).toList();
	}
}
