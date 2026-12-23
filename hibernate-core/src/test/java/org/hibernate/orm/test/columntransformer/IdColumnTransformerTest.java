package org.hibernate.orm.test.columntransformer;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.Hibernate;
import org.hibernate.MappingException;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.sql.Update;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.GenerationType.IDENTITY;
import static jakarta.persistence.GenerationType.SEQUENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.QuerySettings.IN_CLAUSE_PARAMETER_PADDING;

@DomainModel(annotatedClasses = {
		IdColumnTransformerTest.Book.class,
		IdColumnTransformerTest.Review.class,
		// Register the dependent before the entity it derives its identifier from.
		IdColumnTransformerTest.CoverImage.class,
		IdColumnTransformerTest.Cover.class
})
@ServiceRegistry(settings = @Setting(name = IN_CLAUSE_PARAMETER_PADDING, value = "true"))
@SessionFactory(useCollectingStatementObserver = true)
class IdColumnTransformerTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var book = new Book();
			book.id = 3;
			book.isbn = "9781932394153";
			book.title = "Hibernate";
			book.summary = "First edition";
			book.tags.add( "ORM" );
			book.authors.add( "Alex" );
			session.persist( book );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void assignedIdentifier(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			for ( var sql : new String[] {
					"select code from library_book",
					"select book_code from book_details",
					"select owner_id from book_tags"
			} ) {
				assertThat( session.createNativeQuery( sql, Integer.class ).getSingleResult() ).isEqualTo( 13 );
			}
			observer.clear();
			final var book = session.find( Book.class, 3 );
			observer.assertQuery( 0 ).contains( ".code - 10" ).containsPattern( "where .*\\.code=.*\\+ 10" );
			assertThat( book.id ).isEqualTo( 3 );
			assertThat( book.summary ).isEqualTo( "First edition" );
			assertThat( Hibernate.contains( book.tags, "ORM" ) ).isTrue();
			assertThat( Hibernate.isInitialized( book.tags ) ).isFalse();
			assertThat( book.tags ).containsExactly( "ORM" );
			assertThat( session.find( Book.class, 13 ) ).isNull();
			book.title = "Revised";
			book.summary = "Second edition";
		} );
		observer.assertQueries().anySatisfy( sql -> assertThat( sql )
				.contains( "update library_book" ).containsPattern( "where .*code=.*\\+ 10" ) );
		observer.assertQueries().filteredOn( sql -> sql.contains( "merge into book_details" ) )
				.allSatisfy( sql -> assertThat( sql ).contains( "t.book_code=s.book_code" ) );
		scope.inTransaction( session -> {
			final var book = session.createSelectionQuery( "from Book where id = :id", Book.class )
					.setParameter( "id", 3 ).getSingleResult();
			assertThat( book.id ).isEqualTo( 3 );
			assertThat( book.title ).isEqualTo( "Revised" );
			assertThat( book.summary ).isEqualTo( "Second edition" );
			final var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Book.class );
			observer.clear();
			assertThat( persister.getCurrentVersion( book.id, session ) ).isEqualTo( 1 );
			observer.assertQuery( 0 ).containsPattern( "where code=.*\\+ 10" );
			session.remove( book );
		} );
		observer.assertQueries().anySatisfy( sql -> assertThat( sql )
				.contains( "delete from library_book" ).containsPattern( "where .*code=.*\\+ 10" ) );
		scope.inSession( session -> assertThat( session.find( Book.class, 3 ) ).isNull() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void numberedParametersInSimpleUpdate(SessionFactoryScope scope) {
		final var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Book.class );
		final var update = new Update( (position, type) -> "$" + position )
				.setTableName( "library_book" )
				.addAssignment( "title" );
		persister.getRowLocator().applyIdentifierRestrictions(
				persister.getIdentifierTableMapping(),
				update::addRestriction,
				update::addColumnIsNullRestriction
		);
		update.addRestriction( "revision" );
		assertThat( update.toStatementString() )
				.containsSubsequence( "title=$1 where code=", "$2", " + 10 and revision=$3" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void identifierList(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select b.id from Book b where b.id in :ids",
				Integer.class
		).setParameterList( "ids", List.of( 1, 2, 3 ) ).getResultList() ).containsExactly( 3 ) );
		observer.assertQuery( 0 ).contains( ".code in (" ).containsToken( "\\+ 10", 4 );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@RequiresDialect(value = OracleDialect.class, majorVersion = 23, versionMatchMode = VersionMatchMode.OLDER)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void splitIdentifierList(boolean negated, SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		final var ids = IntStream.rangeClosed( 1, 1001 ).boxed().toList();
		final var operator = negated ? " not in " : " in ";
		final var matches = scope.fromSession( session -> session.createSelectionQuery(
				"select b.id from Book b where b.id" + operator + ":ids",
				Integer.class
		).setParameterList( "ids", ids ).getResultList() );
		assertThat( matches ).isEqualTo( negated ? List.of() : List.of( 3 ) );
		observer.assertQuery( 0 ).containsToken( operator, 2 ).contains( negated ? " and " : " or " );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void bulkMutation(boolean hasDetails, SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			if ( !hasDetails ) {
				assertThat( session.createNativeMutationQuery( "delete from book_details" ).executeUpdate() ).isEqualTo( 1 );
			}
			observer.clear();
			assertThat( session.createMutationQuery( "update Book set title = 'Revised', summary = 'Edited' where id = 3" )
					.executeUpdate() ).isEqualTo( 1 );
			observer.assertQueries().filteredOn( sql -> !sql.startsWith( "select" ) ).isNotEmpty()
					.allSatisfy( sql -> assertThat( sql ).doesNotContain( " - 10" ) );
			final var book = session.find( Book.class, 3 );
			assertThat( book.title ).isEqualTo( "Revised" );
			assertThat( book.summary ).isEqualTo( "Edited" );
		} );
		scope.inTransaction( session -> {
			// A restriction on the secondary table requires collecting the IDs before deleting rows.
			final var delete = hasDetails ? "delete Book where id = 3" : "delete Book where summary = 'Edited'";
			observer.clear();
			assertThat( session.createMutationQuery( delete ).executeUpdate() ).isEqualTo( 1 );
			observer.assertQueries().filteredOn( sql -> !sql.startsWith( "select" ) ).isNotEmpty()
					.allSatisfy( sql -> assertThat( sql ).doesNotContain( " - 10" ) );
			assertThat( session.createNativeQuery( "select owner_id from book_tags", Integer.class )
					.getResultList() ).isEmpty();
			assertThat( session.createNativeQuery( "select book_isbn from book_authors", String.class )
					.getResultList() ).isEmpty();
			assertThat( session.find( Book.class, 3 ) ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void differentKeyTransformations(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inSession( session -> session.createSelectionQuery(
				"select r.id from Review r where r.id = r.book.id",
				Integer.class
		).getResultList() );
		observer.assertQuery( 0 ).containsPattern( "where .*\\.review_id - 20.*=.*\\.book_id - 10" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void derivedIdentifier(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var cover = new Cover();
			cover.book = session.getReference( Book.class, 3 );
			session.persist( cover );
			assertThat( cover.id ).isEqualTo( 3 );
			final var image = new CoverImage();
			image.cover = cover;
			session.persist( image );
			assertThat( image.id ).isEqualTo( 3 );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery( "select cover_id from book_cover", Integer.class )
					.getSingleResult() ).isEqualTo( 13 );
			assertThat( session.createNativeQuery( "select image_id from cover_image", Integer.class )
					.getSingleResult() ).isEqualTo( 13 );
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var cover = session.find( Cover.class, 3 );
			observer.assertQuery( 0 ).containsPattern( "\\.code=\\w+\\.cover_id" );
			assertThat( cover.book ).isSameAs( session.find( Book.class, 3 ) );
			final var image = session.find( CoverImage.class, 3 );
			assertThat( image.cover ).isSameAs( cover );
			session.remove( image );
			session.remove( cover );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void sequenceAndForeignKey(SessionFactoryScope scope) {
		final var id = scope.fromTransaction( session -> {
			final var review = new Review();
			review.book = session.getReference( Book.class, 3 );
			session.persist( review );
			return review.id;
		} );
		scope.inTransaction( session -> {
			final var stored = session.createNativeQuery(
					"select review_id, book_id from book_review",
					Object[].class
			).getSingleResult();
			assertThat( ( (Number) stored[0] ).intValue() ).isEqualTo( id + 20 );
			assertThat( ( (Number) stored[1] ).intValue() ).isEqualTo( 13 );
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertThat( session.createSelectionQuery(
					"select r.id from Review r join r.book b where b.id = :id",
					Integer.class
			).setParameter( "id", 3 ).getSingleResult() ).isEqualTo( id );
			observer.assertQuery( 0 ).containsPattern( "\\.code=\\w+\\.book_id" );
			assertThat( session.createSelectionQuery(
					"select r.id from Review r where r.book.id = :id",
					Integer.class
			).setParameter( "id", 3 ).getSingleResult() ).isEqualTo( id );
			observer.assertQuery( 1 ).containsPattern( "where .*\\.book_id=.*\\+ 10" );
			final var review = session.find( Review.class, id );
			assertThat( review.book ).isSameAs( session.find( Book.class, 3 ) );
			session.remove( review );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsIdentityColumns.class)
	void rejectIdentity(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( MetadataBuildingHelper.buildMetadata( scope.getRegistry(), new MappingSources()
				.addManagedClass( IdentityBook.class ) ) ).close() )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "IdentityBook.id" )
				.hasMessageContaining( "generated on execution" )
				.hasMessageContaining( "@ColumnTransformer" );
	}

	@Entity(name = "Book")
	@Table(name = "library_book")
	@SecondaryTable(name = "book_details", pkJoinColumns = @PrimaryKeyJoinColumn(name = "book_code"))
	static class Book {
		@Id
		@Column(name = "code")
		@ColumnTransformer(read = "code - 10", write = "? + 10")
		int id;

		@Version
		int revision;

		@Column(name = "isbn", unique = true, nullable = false)
		String isbn;

		String title;

		@Column(table = "book_details")
		String summary;

		@ElementCollection
		@CollectionTable(name = "book_tags", joinColumns = @JoinColumn(name = "owner_id"))
		Set<String> tags = new HashSet<>();

		@ElementCollection
		@CollectionTable(name = "book_authors",
				joinColumns = @JoinColumn(name = "book_isbn", referencedColumnName = "isbn"))
		Set<String> authors = new HashSet<>();
	}

	@Entity(name = "Cover")
	@Table(name = "book_cover")
	static class Cover {
		@Id
		Integer id;

		@MapsId
		@OneToOne
		@JoinColumn(name = "cover_id")
		Book book;
	}

	@Entity(name = "CoverImage")
	@Table(name = "cover_image")
	static class CoverImage {
		@Id
		Integer id;

		@MapsId
		@OneToOne
		@JoinColumn(name = "image_id")
		Cover cover;
	}

	@Entity(name = "Review")
	@Table(name = "book_review")
	static class Review {
		@Id
		@GeneratedValue(strategy = SEQUENCE)
		@Column(name = "review_id")
		@ColumnTransformer(read = "review_id - 20", write = "? + 20")
		Integer id;

		@ManyToOne
		@JoinColumn(name = "book_id")
		Book book;
	}

	@Entity(name = "IdentityBook")
	static class IdentityBook {
		@Id
		@GeneratedValue(strategy = IDENTITY)
		@Column(name = "code")
		@ColumnTransformer(read = "code - 10", write = "? + 10")
		int id;
	}
}
