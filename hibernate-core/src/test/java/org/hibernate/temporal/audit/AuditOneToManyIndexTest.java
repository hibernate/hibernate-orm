package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.Hibernate;
import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.CollectionLookupLoader;
import org.hibernate.loader.ast.internal.CollectionLookupLoader.Operation;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.RestrictionRendering;
import org.hibernate.sql.Template;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseImpl;
import org.hibernate.sql.ast.spi.query.from.CollectionTableGroup;
import org.hibernate.sql.ast.spi.query.from.CorrelatedPluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.DelegatingTableGroup;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.MappedByTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.StandardVirtualTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The index of an audited unidirectional one-to-many collection, an order column
 * or a map key column in the table of the element, is audited with the collection,
 * and read at a changeset. A map key which is an attribute of the element, or an
 * association of the element, is read from the audit table of the element, and an
 * association referring to a unique key is looked up by the identifier of the key.
 */
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditOneToManyIndexTest.Playlist.class,
		AuditOneToManyIndexTest.Track.class,
		AuditOneToManyIndexTest.Shelf.class,
		AuditOneToManyIndexTest.Book.class,
		AuditOneToManyIndexTest.Label.class,
		AuditOneToManyIndexTest.Directory.class,
		AuditOneToManyIndexTest.DirectoryEntry.class,
		AuditOneToManyIndexTest.Bookcase.class,
		AuditOneToManyIndexTest.Novel.class,
		AuditOneToManyIndexTest.Genre.class,
		AuditOneToManyIndexTest.Cabinet.class,
		AuditOneToManyIndexTest.Dossier.class,
		AuditOneToManyIndexTest.Tag.class
})
@ServiceRegistry(settings = @Setting(name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.AuditOneToManyIndexTest$ChangesetIds"))
class AuditOneToManyIndexTest {

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void unquotedMembershipColumnsIgnoreCase(SessionFactoryScope scope) {
		final var membership = membershipTableGroup( scope );
		assertSame( membership, membership.getTableGroupForColumn( "PLAYLIST_ID" ) );
		assertSame( membership, membership.getTableGroupForColumn( "TRACK_INDEX" ) );
		assertSame( membership.getElementTableGroup(), membership.getTableGroupForColumn( "ID" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void defaultColumnRoutingUsesExpressionTableGroup(SessionFactoryScope scope) {
		final var membership = membershipTableGroup( scope );
		final var expressionGroup = membership.getElementTableGroup();
		final var group = new StandardTableGroup(
				true,
				membership.getNavigablePath(),
				membership.getModelPart(),
				"m",
				membership.getPrimaryTableReference(),
				null,
				scope.getSessionFactory()
		) {
			@Override
			public TableGroup getExpressionTableGroup() {
				return expressionGroup;
			}
		};
		assertSame( expressionGroup, group.getTableGroupForColumn( "ID" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "delegating", "virtual", "mappedBy", "correlated", "lazy" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void wrappedMembershipColumnRouting(String wrapper, SessionFactoryScope scope) {
		final var membership = membershipTableGroup( scope );
		final var path = membership.getNavigablePath().append( "wrapped" );
		final var factory = scope.getSessionFactory();
		final TableGroup wrapped = switch ( wrapper ) {
			case "delegating" -> new DelegatingTableGroup() {
				@Override
				protected TableGroup getTableGroup() {
					return membership;
				}
			};
			case "virtual" -> new StandardVirtualTableGroup( path, membership.getModelPart(), membership, false );
			case "mappedBy" -> new MappedByTableGroup(
					path,
					membership.getModelPart(),
					membership,
					false,
					membership,
					(producer, navigablePath, modelPart) -> false
			);
			case "correlated" -> new CorrelatedPluralTableGroup(
					membership,
					new SqlAliasBaseImpl( "c" ),
					new QuerySpec( false ),
					predicate -> {},
					factory
			);
			case "lazy" -> new LazyTableGroup(
					true,
					path,
					false,
					() -> membership,
					(producer, navigablePath, modelPart) -> false,
					membership.getModelPart(),
					null,
					new SqlAliasBaseImpl( "l" ),
					factory,
					null
			);
			default -> throw new IllegalArgumentException( wrapper );
		};
		if ( wrapped instanceof LazyTableGroup lazy ) {
			assertFalse( lazy.isInitialized() );
		}
		assertSame( wrapped, wrapped.getTableGroupForColumn( "TRACK_INDEX" ) );
		assertSame( membership.getElementTableGroup(), wrapped.getTableGroupForColumn( "ID" ) );
		assertSame( membership.getElementTableGroup(), wrapped.getExpressionTableGroup() );
		assertEquals( membership.getColumnReferenceOverrides(), wrapped.getColumnReferenceOverrides() );
		assertEquals(
				"m.TRACK_INDEX > 0 and " + Template.TEMPLATE + ".id > 0",
				RestrictionRendering.qualifyColumnReferences(
						Template.TEMPLATE + ".TRACK_INDEX > 0 and " + Template.TEMPLATE + ".id > 0",
						Template.TEMPLATE,
						wrapped,
						true
				)
		);
	}

	private static CollectionTableGroup membershipTableGroup(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var mappings = factory.getMappingMetamodel();
		final var tracks = mappings.getCollectionDescriptor( Playlist.class.getName() + ".tracks" );
		final var attribute = tracks.getAttributeMapping();
		final var path = new NavigablePath( tracks.getRole() );
		final var membership = new CollectionTableGroup(
				true,
				path,
				attribute,
				false,
				null,
				new NamedTableReference(
						attribute.getAuxiliaryMapping().resolveTableName( tracks.getTableName() ),
						"m"
				),
				true,
				new SqlAliasBaseImpl( "m" ),
				table -> false,
				null,
				factory
		);
		final var element = new StandardTableGroup(
				true,
				path.append( "{element}" ),
				mappings.getEntityDescriptor( Track.class ),
				"t",
				new NamedTableReference( tracks.getTableName(), "t" ),
				null,
				factory
		);
		membership.registerElementTableGroup(
				new TableGroupJoin( element.getNavigablePath(), SqlAstJoinType.INNER, element )
		);
		return membership;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void readOnlyAttributesOfMovedTrack(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var source = new Playlist();
			source.id = 2;
			source.tracks.add( track( session, 5 ) );
			session.persist( source );
			final var target = new Playlist();
			target.id = 3;
			target.tracks.add( track( session, 4 ) );
			session.persist( target );
		} );
		final var changeset = scope.fromTransaction( session -> {
			final var source = session.find( Playlist.class, 2 );
			final var target = session.find( Playlist.class, 3 );
			target.tracks.add( source.tracks.remove( 0 ) );
			return session.getCurrentChangesetIdentifier();
		} );

		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession()) {
			final var row = session.createSelectionQuery(
					"select t.playlistId, t.trackIndex from Playlist p join p.tracks t where p.id = 3 and t.id = 5",
					Object[].class
			).getSingleResult();
			assertArrayEquals( new Object[] { 3, 1 }, row );
			final var trackId = session.createSelectionQuery(
					"select t.id from Playlist p join p.tracks t where t.playlistId = 3 and t.trackIndex = 1",
					Integer.class
			).getSingleResult();
			assertEquals( 5, trackId );
		}
	}

	@Test
	void orderColumnOfJoinColumn(SessionFactoryScope scope) {
		final Object first = scope.fromTransaction( session -> {
			final var playlist = new Playlist();
			playlist.tracks.add( track( session, 1 ) );
			playlist.tracks.add( track( session, 2 ) );
			session.persist( playlist );
			return session.getCurrentChangesetIdentifier();
		} );
		final Object second = scope.fromTransaction( session -> {
			final var tracks = session.find( Playlist.class, 1 ).tracks;
			tracks.add( tracks.remove( 0 ) );
			return session.getCurrentChangesetIdentifier();
		} );

		assertEquals( List.of( 1, 2 ), tracksAt( scope, first ) );
		assertEquals( List.of( 2, 1 ), tracksAt( scope, second ) );
		try (var session = scope.getSessionFactory().withOptions().atChangeset( first ).openSession()) {
			final var tracks = session.find( Playlist.class, 1 ).tracks;
			assertSame( session.find( Track.class, 2 ), Hibernate.get( tracks, 1 ) );
			assertEquals( 2, Hibernate.size( tracks ) );
			assertFalse( Hibernate.isInitialized( tracks ) );
		}
	}

	@Test
	void mapKeyColumnOfJoinColumn(SessionFactoryScope scope) {
		final Object first = scope.fromTransaction( session -> {
			final var label = new Label();
			label.id = 1;
			session.persist( label );
			final var other = new Label();
			other.id = 2;
			session.persist( other );
			final var book = new Book();
			book.id = 1;
			session.persist( book );
			final var shelf = new Shelf();
			shelf.books.put( label, book );
			session.persist( shelf );
			return session.getCurrentChangesetIdentifier();
		} );
		final Object second = scope.fromTransaction( session -> {
			final var books = session.find( Shelf.class, 1 ).books;
			books.put( session.find( Label.class, 2 ), books.remove( session.find( Label.class, 1 ) ) );
			return session.getCurrentChangesetIdentifier();
		} );

		try (var session = scope.getSessionFactory().withOptions().atChangeset( first ).openSession()) {
			final var books = session.find( Shelf.class, 1 ).books;
			assertSame( session.find( Book.class, 1 ), Hibernate.get( books, session.find( Label.class, 1 ) ) );
			assertNull( Hibernate.get( books, session.find( Label.class, 2 ) ) );
			assertFalse( Hibernate.isInitialized( books ) );
			assertEquals( Map.of( 1, 1 ), labels( books ) );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( second ).openSession()) {
			assertEquals( Map.of( 2, 1 ), labels( session.find( Shelf.class, 1 ).books ) );
		}
	}

	@Test
	void mapKeyAttributeOfJoinColumn(SessionFactoryScope scope) {
		final Object first = scope.fromTransaction( session -> {
			final var directory = new Directory();
			directory.entries.put( "a", entry( session, 1, "a" ) );
			session.persist( directory );
			return session.getCurrentChangesetIdentifier();
		} );
		final Object second = scope.fromTransaction( session -> {
			session.find( Directory.class, 1 ).entries.put( "b", entry( session, 2, "b" ) );
			return session.getCurrentChangesetIdentifier();
		} );
		final Object third = scope.fromTransaction( session -> {
			session.find( Directory.class, 1 ).entries.remove( "a" );
			return session.getCurrentChangesetIdentifier();
		} );

		try (var session = scope.getSessionFactory().withOptions().atChangeset( first ).openSession()) {
			final var entries = session.find( Directory.class, 1 ).entries;
			assertSame( session.find( DirectoryEntry.class, 1 ), Hibernate.get( entries, "a" ) );
			assertNull( Hibernate.get( entries, "b" ) );
			assertTrue( containsKey( session, Directory.class, "entries", "a" ) );
			assertFalse( containsKey( session, Directory.class, "entries", "b" ) );
			assertFalse( Hibernate.isInitialized( entries ) );
			assertEquals( Map.of( "a", 1 ), codes( entries ) );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( second ).openSession()) {
			assertEquals( Map.of( "a", 1, "b", 2 ), codes( session.find( Directory.class, 1 ).entries ) );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( third ).openSession()) {
			final var entries = session.find( Directory.class, 1 ).entries;
			assertNull( Hibernate.get( entries, "a" ) );
			assertSame( session.find( DirectoryEntry.class, 2 ), Hibernate.get( entries, "b" ) );
			assertEquals( Map.of( "b", 2 ), codes( entries ) );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void mapKeyAssociationOfJoinColumn(SessionFactoryScope scope) {
		final Object first = scope.fromTransaction( session -> {
			final var bookcase = new Bookcase();
			bookcase.novels.put( genre( session, 1 ), novel( session, 1, 1 ) );
			genre( session, 2 );
			session.persist( bookcase );
			return session.getCurrentChangesetIdentifier();
		} );
		final Object second = scope.fromTransaction( session -> {
			session.find( Bookcase.class, 1 ).novels.put( session.find( Genre.class, 2 ), novel( session, 2, 2 ) );
			return session.getCurrentChangesetIdentifier();
		} );
		final Object third = scope.fromTransaction( session -> {
			session.find( Bookcase.class, 1 ).novels.remove( session.find( Genre.class, 1 ) );
			return session.getCurrentChangesetIdentifier();
		} );

		try (var session = scope.getSessionFactory().withOptions().atChangeset( first ).openSession()) {
			final var novels = session.find( Bookcase.class, 1 ).novels;
			assertSame( session.find( Novel.class, 1 ), Hibernate.get( novels, session.find( Genre.class, 1 ) ) );
			assertNull( Hibernate.get( novels, session.find( Genre.class, 2 ) ) );
			assertFalse( Hibernate.isInitialized( novels ) );
			assertEquals( Map.of( 1, 1 ), genres( novels ) );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( second ).openSession()) {
			assertEquals( Map.of( 1, 1, 2, 2 ), genres( session.find( Bookcase.class, 1 ).novels ) );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( third ).openSession()) {
			final var novels = session.find( Bookcase.class, 1 ).novels;
			assertNull( Hibernate.get( novels, session.find( Genre.class, 1 ) ) );
			assertEquals( Map.of( 2, 2 ), genres( novels ) );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void mapKeyAssociationReferringToUniqueKey(SessionFactoryScope scope) {
		final Object changeset = scope.fromTransaction( session -> {
			// the code of each tag is the identifier of the other
			final var first = new Tag();
			first.id = 1;
			first.code = 2;
			session.persist( first );
			final var second = new Tag();
			second.id = 2;
			second.code = 1;
			session.persist( second );
			final var dossier = new Dossier();
			dossier.id = 1;
			dossier.tag = first;
			session.persist( dossier );
			final var cabinet = new Cabinet();
			cabinet.dossiers.put( first, dossier );
			session.persist( cabinet );
			return session.getCurrentChangesetIdentifier();
		} );

		scope.inSession( session -> assertDossiers( session ) );
		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession()) {
			assertDossiers( session );
		}
	}

	private static void assertDossiers(org.hibernate.Session session) {
		final var dossiers = session.find( Cabinet.class, 1 ).dossiers;
		assertSame( session.find( Dossier.class, 1 ), Hibernate.get( dossiers, session.find( Tag.class, 1 ) ) );
		assertNull( Hibernate.get( dossiers, session.find( Tag.class, 2 ) ) );
		assertFalse( Hibernate.isInitialized( dossiers ) );
		assertTrue( containsKey( session, Cabinet.class, "dossiers", session.find( Tag.class, 1 ) ) );
		assertFalse( containsKey( session, Cabinet.class, "dossiers", session.find( Tag.class, 2 ) ) );
	}

	/**
	 * The lookup of a key of the map of the owner with identifier 1, which only an
	 * extra-lazy map performs, and so no map mapped by {@code @MapKey}, since only a
	 * collection mapped in XML is extra-lazy.
	 */
	static boolean containsKey(org.hibernate.Session session, Class<?> owner, String role, Object key) {
		final var implementor = (SharedSessionContractImplementor) session;
		final var collection =
				implementor.getFactory().getMappingMetamodel()
						.getCollectionDescriptor( owner.getName() + "." + role )
						.getAttributeMapping();
		return new CollectionLookupLoader( collection, Operation.INDEX_EXISTS, implementor.getLoadQueryInfluencers() )
				.exists( 1, key, implementor );
	}

	private static Genre genre(SharedSessionContract session, int id) {
		final var genre = new Genre();
		genre.id = id;
		( (org.hibernate.Session) session ).persist( genre );
		return genre;
	}

	private static Novel novel(SharedSessionContract session, int id, int genre) {
		final var novel = new Novel();
		novel.id = id;
		novel.genre = ( (org.hibernate.Session) session ).find( Genre.class, genre );
		( (org.hibernate.Session) session ).persist( novel );
		return novel;
	}

	private static Map<Integer, Integer> genres(Map<Genre, Novel> novels) {
		final Map<Integer, Integer> ids = new HashMap<>();
		novels.forEach( (genre, novel) -> ids.put( genre.id, novel.id ) );
		return ids;
	}

	private static DirectoryEntry entry(SharedSessionContract session, int id, String code) {
		final var entry = new DirectoryEntry();
		entry.id = id;
		entry.code = code;
		( (org.hibernate.Session) session ).persist( entry );
		return entry;
	}

	private static Map<String, Integer> codes(Map<String, DirectoryEntry> entries) {
		final Map<String, Integer> ids = new HashMap<>();
		entries.forEach( (code, entry) -> ids.put( code, entry.id ) );
		return ids;
	}

	private static Track track(SharedSessionContract session, int id) {
		final var track = new Track();
		track.id = id;
		( (org.hibernate.Session) session ).persist( track );
		return track;
	}

	private static List<Integer> tracksAt(SessionFactoryScope scope, Object changeset) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession()) {
			return session.find( Playlist.class, 1 ).tracks.stream().map( track -> track.id ).toList();
		}
	}

	private static Map<Integer, Integer> labels(Map<Label, Book> books) {
		final Map<Integer, Integer> ids = new HashMap<>();
		books.forEach( (label, book) -> ids.put( label.id, book.id ) );
		return ids;
	}

	@Audited
	@Entity(name = "Playlist")
	static class Playlist {
		@Id
		int id = 1;
		@OneToMany
		@JoinColumn(name = "playlist_id")
		@OrderColumn(name = "track_index")
		List<Track> tracks = new ArrayList<>();
	}

	@Audited
	@Entity(name = "Track")
	static class Track {
		@Id
		int id;
		@Column(name = "playlist_id", insertable = false, updatable = false)
		Integer playlistId;
		@Column(name = "track_index", insertable = false, updatable = false)
		Integer trackIndex;
	}

	@Audited
	@Entity(name = "Shelf")
	static class Shelf {
		@Id
		int id = 1;
		@OneToMany
		@JoinColumn(name = "shelf_id")
		@MapKeyJoinColumn(name = "label_id", nullable = true)
		Map<Label, Book> books = new HashMap<>();
	}

	@Audited
	@Entity(name = "Book")
	static class Book {
		@Id
		int id;
	}

	@Audited
	@Entity(name = "Label")
	static class Label {
		@Id
		int id;
	}

	@Audited
	@Entity(name = "Directory")
	static class Directory {
		@Id
		int id = 1;
		@OneToMany
		@JoinColumn(name = "directory_id")
		@MapKey(name = "code")
		Map<String, DirectoryEntry> entries = new HashMap<>();
	}

	@Audited
	@Entity(name = "DirectoryEntry")
	static class DirectoryEntry {
		@Id
		int id;
		String code;
	}

	@Audited
	@Entity(name = "Bookcase")
	static class Bookcase {
		@Id
		int id = 1;
		@OneToMany
		@JoinColumn(name = "bookcase_id")
		@MapKey(name = "genre")
		Map<Genre, Novel> novels = new HashMap<>();
	}

	@Audited
	@Entity(name = "Novel")
	static class Novel {
		@Id
		int id;
		@ManyToOne
		Genre genre;
	}

	@Audited
	@Entity(name = "Genre")
	static class Genre {
		@Id
		int id;
	}

	@Audited
	@Entity(name = "Cabinet")
	static class Cabinet {
		@Id
		int id = 1;
		@OneToMany
		@JoinColumn(name = "cabinet_id")
		@MapKey(name = "tag")
		Map<Tag, Dossier> dossiers = new HashMap<>();
	}

	@Audited
	@Entity(name = "Dossier")
	static class Dossier {
		@Id
		int id;
		@ManyToOne
		@JoinColumn(name = "tag_code", referencedColumnName = "code")
		Tag tag;
	}

	@Audited
	@Entity(name = "Tag")
	static class Tag {
		@Id
		int id;
		@Column(unique = true)
		int code;
	}

	public static class ChangesetIds implements ChangesetIdentifierSupplier<Integer> {
		private int changeset;

		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++changeset;
		}
	}
}
