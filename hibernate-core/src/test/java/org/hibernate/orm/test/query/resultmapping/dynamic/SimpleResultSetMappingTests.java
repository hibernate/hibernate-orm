package org.hibernate.orm.test.query.resultmapping.dynamic;

import jakarta.persistence.Tuple;
import jakarta.persistence.LockModeType;
import jakarta.persistence.sql.ResultSetMapping;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/// Tests for [ResultSetMapping] creation/usage.
///
/// @author Steve Ebersole
@DomainModel( annotatedClasses = { Book.class, DropDownItem.class })
@SessionFactory
public class SimpleResultSetMappingTests {
	@BeforeEach
	void setUp(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			session.persist( new Book( 1, "The Fellowship of the Ring", "123-456", LocalDate.now() ) );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope factoryScope) {
		factoryScope.dropData();
	}

	@Test
	void testColumnMappings(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.column( "id", Integer.class );
			var result = session.createNativeQuery( "select id from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( result.get( 0 ) ).isInstanceOf( Integer.class );
		} );
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.column( "name", String.class );
			var result = session.createNativeQuery( "select name from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( result.get( 0 ) ).isInstanceOf( String.class );
		} );
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.column( "published", LocalDate.class );
			var result = session.createNativeQuery( "select published from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( result.get( 0 ) ).isInstanceOf( LocalDate.class );
		} );
	}

	@Test
	void testWithResultSetMapping(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var query =
					session.createNativeQuery( "select id, name from books where id = :id" )
							.setParameter( "id", 1 );
			var mapping = ResultSetMapping.constructor(
					DropDownItem.class,
					ResultSetMapping.column( "id", Integer.class ),
					ResultSetMapping.column( "name", String.class )
			);

			var result =
					query.withResultSetMapping( mapping )
							.getSingleResult();

			assertThat( result )
					.extracting( "key", "text" )
					.containsExactly( 1, "The Fellowship of the Ring" );
		} );
	}

	/// @see NamedToDynamicTests#testConstructorConversions
	@Test
	void testConstructorMappings(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.constructor(
					Book.class,
					ResultSetMapping.column( "id", Integer.class ),
					ResultSetMapping.column( "name", String.class ),
					ResultSetMapping.column( "isbn", String.class ),
					ResultSetMapping.column( "published", LocalDate.class )
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( result.get( 0 ) ).isInstanceOf( Book.class );
		} );

		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.constructor(
					DropDownItem.class,
					ResultSetMapping.column( "id", Integer.class ),
					ResultSetMapping.column( "name", String.class )
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( result.get( 0 ) ).isInstanceOf( DropDownItem.class );
		} );

		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.constructor(
					NestedDropDownItem.class,
					ResultSetMapping.column( "isbn", String.class ),
					ResultSetMapping.column( "name", String.class ),
					ResultSetMapping.constructor(
							DropDownItem.class,
							ResultSetMapping.column( "id", Integer.class ),
							ResultSetMapping.column( "name", String.class )
					)
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( result.get( 0 ) ).isInstanceOf( NestedDropDownItem.class );
		} );
	}

	@Test
	void testEntityMapping(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Book.class,
					ResultSetMapping.field( Book_.id, "id" ),
					ResultSetMapping.field( Book_.name, "name" ),
					ResultSetMapping.field( Book_.isbn, "isbn" ),
					ResultSetMapping.field( Book_.published, "published" )
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( result.get( 0 ) ).isInstanceOf( Book.class );
		} );
	}

	@Test
	@JiraKey("HHH-21449")
	void testEntityMappingWithoutFields(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity( Book.class );
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( session.getIdentifier( result.get( 0 ) ) ).isEqualTo( 1 );
			assertThat( result.get( 0 ) ).isSameAs( session.find( Book.class, 1 ) );
		} );
	}

	@Test
	@JiraKey("HHH-21449")
	void testEntityMappingWithoutIdentifierField(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Book.class,
					ResultSetMapping.field( Book_.name, "name" )
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			assertThat( session.getIdentifier( result.get( 0 ) ) ).isEqualTo( 1 );
			assertThat( result.get( 0 ) ).isSameAs( session.find( Book.class, 1 ) );
		} );
	}

	@Test
	void testEntityMappingWithLockMode(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Book.class,
					ResultSetMapping.field( Book_.id, "id" ),
					ResultSetMapping.field( Book_.name, "name" ),
					ResultSetMapping.field( Book_.isbn, "isbn" ),
					ResultSetMapping.field( Book_.published, "published" )
			).withLockMode( LockModeType.PESSIMISTIC_WRITE );
			var result = session.createNativeQuery( "select * from books where id = 1", mapping )
					.getSingleResult();

			assertThat( session.getLockMode( result ) ).isEqualTo( LockModeType.PESSIMISTIC_WRITE );
		} );
	}

	@Test
	void testTupleMapping(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.tuple(
					ResultSetMapping.column( "id", Integer.class ),
					ResultSetMapping.column( "name", String.class ),
					ResultSetMapping.column( "isbn", String.class ),
					ResultSetMapping.column( "published", LocalDate.class )
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );

			final Tuple tuple = result.get( 0 );
			assertThat( tuple.getElements() ).hasSize( 4 );
			// should be the id
			assertThat( tuple.get( "id" ) ).isEqualTo( 1 );
			assertThat( tuple.get( 0 ) ).isEqualTo( 1 );
			// should be the name
			assertThat( tuple.get( "name" ) ).isEqualTo( "The Fellowship of the Ring" );
			assertThat( tuple.get( 1 ) ).isEqualTo( "The Fellowship of the Ring" );
		} );

		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.tuple(
					ResultSetMapping.constructor(
							DropDownItem.class,
							ResultSetMapping.column( "id", Integer.class ),
							ResultSetMapping.column( "name", String.class )
					),
					ResultSetMapping.column( "isbn", String.class ),
					ResultSetMapping.column( "published", LocalDate.class )
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );

			final Tuple tuple = result.get( 0 );
			assertThat( tuple.getElements() ).hasSize( 3 );
			// note: currently not an easy way to alias the constructor mapping
			assertThat( tuple.get( 0 ) ).isInstanceOf( DropDownItem.class );
			assertThat( tuple.get( 1 ) ).isEqualTo( "123-456" );
			assertThat( tuple.get( "isbn" ) ).isEqualTo( "123-456" );
		} );
	}

	@Test
	void testTupleMappingWithColumnAliases(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var idMapping = ResultSetMapping.column( "id", Integer.class ).withAlias( "bookId" );
			var nameMapping = ResultSetMapping.column( "name", String.class ).withAlias( "bookTitle" );
			var mapping = ResultSetMapping.tuple( idMapping, nameMapping );
			var result = session.createNativeQuery( "select id, name from books", mapping ).list();
			assertThat( result ).hasSize( 1 );

			final Tuple tuple = result.get( 0 );
			assertThat( tuple.getElements() ).extracting( "alias" )
					.containsExactly( "bookId", "bookTitle" );
			assertThat( tuple.get( idMapping ) ).isEqualTo( 1 );
			assertThat( tuple.get( nameMapping ) ).isEqualTo( "The Fellowship of the Ring" );
			assertThat( tuple.get( "bookId", Integer.class ) ).isEqualTo( 1 );
			assertThat( tuple.get( "bookTitle", String.class ) ).isEqualTo( "The Fellowship of the Ring" );
			assertThat( tuple.get( 0, Integer.class ) ).isEqualTo( 1 );
			assertThat( tuple.get( 1, String.class ) ).isEqualTo( "The Fellowship of the Ring" );
			assertThat( tuple.toArray() ).containsExactly( 1, "The Fellowship of the Ring" );
		} );
	}

	@Test
	void testTupleMappingWithConstructorAlias(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var itemMapping = ResultSetMapping.constructor(
					DropDownItem.class,
					ResultSetMapping.column( "id", Integer.class ),
					ResultSetMapping.column( "name", String.class )
			).withAlias( "item" );
			var isbnMapping = ResultSetMapping.column( "isbn", String.class ).withAlias( "bookIsbn" );
			var mapping = ResultSetMapping.tuple( itemMapping, isbnMapping );
			var result = session.createNativeQuery( "select id, name, isbn from books", mapping ).list();
			assertThat( result ).hasSize( 1 );

			final Tuple tuple = result.get( 0 );
			assertThat( tuple.getElements() ).extracting( "alias" )
					.containsExactly( "item", "bookIsbn" );
			assertThat( tuple.get( itemMapping ) ).isInstanceOf( DropDownItem.class );
			assertThat( tuple.get( "item", DropDownItem.class ) )
					.extracting( "key", "text" )
					.containsExactly( 1, "The Fellowship of the Ring" );
			assertThat( tuple.get( isbnMapping ) ).isEqualTo( "123-456" );
			assertThat( tuple.get( "bookIsbn", String.class ) ).isEqualTo( "123-456" );
		} );
	}

	@Test
	void testTupleMappingWithEntityAlias(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var bookMapping = ResultSetMapping.entity(
					Book.class,
					ResultSetMapping.field( Book_.id, "id" ),
					ResultSetMapping.field( Book_.name, "name" ),
					ResultSetMapping.field( Book_.isbn, "isbn" ),
					ResultSetMapping.field( Book_.published, "published" )
			).withAlias( "book" );
			var labelMapping = ResultSetMapping.column( "label", String.class ).withAlias( "label" );
			var mapping = ResultSetMapping.tuple( bookMapping, labelMapping );
			var result = session.createNativeQuery(
					"select id, name, isbn, published, name as label from books",
					mapping
			).list();
			assertThat( result ).hasSize( 1 );

			final Tuple tuple = result.get( 0 );
			assertThat( tuple.getElements() ).extracting( "alias" )
					.containsExactly( "book", "label" );
			assertThat( tuple.get( bookMapping ) ).isInstanceOf( Book.class );
			assertThat( tuple.get( "book", Book.class ) ).isInstanceOf( Book.class );
			assertThat( tuple.get( labelMapping ) ).isEqualTo( "The Fellowship of the Ring" );
			assertThat( tuple.get( "label", String.class ) ).isEqualTo( "The Fellowship of the Ring" );
		} );
	}

	@Test
	void testCompoundMapping(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.compound(
					ResultSetMapping.column( "id", Integer.class ),
					ResultSetMapping.column( "name", String.class ),
					ResultSetMapping.column( "isbn", String.class ),
					ResultSetMapping.column( "published", LocalDate.class )
			);
			var result = session.createNativeQuery( "select * from books", mapping ).list();
			assertThat( result ).hasSize( 1 );
			final Object[] row = result.get( 0 );
			assertThat( row ).hasSize( 4 );
			// should be the id
			assertThat( row[0] ).isEqualTo( 1 );
			// should be the name
			assertThat( row[1] ).isEqualTo( "The Fellowship of the Ring" );
		} );
	}

	@Test
	@SkipForDialect(dialectClass = SQLServerDialect.class,
			reason = "FOR UPDATE clause allowed only for DECLARE CURSOR")
	void testCompoundEntityMappingWithLockMode(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var bookMapping = ResultSetMapping.entity(
					Book.class,
					ResultSetMapping.field( Book_.id, "id" ),
					ResultSetMapping.field( Book_.name, "name" ),
					ResultSetMapping.field( Book_.isbn, "isbn" ),
					ResultSetMapping.field( Book_.published, "published" )
			).withLockMode( LockModeType.PESSIMISTIC_WRITE );
			var mapping = ResultSetMapping.compound(
					bookMapping,
					ResultSetMapping.column( "label", String.class )
			);

			var result = session.createNativeQuery(
					"select id, name, isbn, published, name as label from books where id = 1 for update",
					mapping
			).getSingleResult();

			assertThat( result[0] ).isInstanceOf( Book.class );
			assertThat( result[1] ).isEqualTo( "The Fellowship of the Ring" );
			assertThat( session.getLockMode( result[0] ) ).isEqualTo( LockModeType.PESSIMISTIC_WRITE );
		} );
	}
}
