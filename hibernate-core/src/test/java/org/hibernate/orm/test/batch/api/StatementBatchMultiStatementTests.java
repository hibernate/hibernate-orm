package org.hibernate.orm.test.batch.api;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import org.hibernate.Batch;
import org.hibernate.batch.UnbatchableStatementException;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.hibernate.orm.test.batch.api.StatementBatchTests.countBatchExecutions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Tests of [Batch] for statements which translate to more than one JDBC
/// statement.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = {
		StatementBatchMultiStatementTests.Article.class,
		StatementBatchMultiStatementTests.Circle.class,
		StatementBatchMultiStatementTests.Square.class,
		StatementBatchMultiStatementTests.Animal.class,
		StatementBatchMultiStatementTests.Dog.class,
		StatementBatchMultiStatementTests.Product.class
})
@SessionFactory(useCollectingStatementInspector = true)
public class StatementBatchMultiStatementTests {
	private static final String DELETE_ARTICLE = "delete from Article where id = :id";
	private static final String SHAPE =
			"org.hibernate.orm.test.batch.api.StatementBatchMultiStatementTests$Shape";

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 5; i++ ) {
				final var article = new Article();
				article.id = i;
				article.title = "article" + i;
				article.tags.add( "tag" + i );
				article.tags.add( "common" );
				article.authors.add( "author" + i );
				session.persist( article );

				final var circle = new Circle();
				circle.id = i;
				circle.code = "shape" + i;
				session.persist( circle );
				final var square = new Square();
				square.id = i;
				square.code = "shape" + i;
				session.persist( square );

				final var dog = new Dog();
				dog.id = i;
				dog.name = "dog" + i;
				dog.breed = "breed" + i;
				session.persist( dog );
			}
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void statementLimit(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// the deletion of an Article is three JDBC statements
			final var exception = assertThrows(
					UnbatchableStatementException.class,
					() -> session.createBatch( DELETE_ARTICLE, new Batch.Size( 5 ) )
			);
			assertEquals( DELETE_ARTICLE, exception.getStatement() );
			for ( int limit : new int[] {1, 2} ) {
				assertThrows(
						UnbatchableStatementException.class,
						() -> session.createBatch(
								DELETE_ARTICLE,
								new Batch.Size( 5 ),
								new Batch.JdbcStatementLimit( limit )
						)
				);
			}
			session.createBatch( DELETE_ARTICLE, new Batch.Size( 5 ), new Batch.JdbcStatementLimit( 3 ) ).close();
			session.createBatch( DELETE_ARTICLE, new Batch.Size( 5 ), new Batch.JdbcStatementLimit( 10 ) ).close();
			// a limit has no bearing on a statement which is one JDBC statement
			session.createBatch(
					"update Article set title = :title where id = :id",
					new Batch.Size( 5 ),
					new Batch.JdbcStatementLimit( 1 )
			).close();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void deleteWithCollectionTables(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			final var executions = countBatchExecutions( session );
			inspector.clear();
			final int[] expected = {1, 1, 1, 0};
			final List<Long> chunks = new ArrayList<>();
			final var batch = session.createBatch(
					DELETE_ARTICLE,
					new Batch.Size( 2 ),
					new Batch.JdbcStatementLimit( 3 ),
					new Batch.ChunkObserver( chunk -> {
						chunks.add( chunk.getFirstRow() );
						for ( int i = 0; i < chunk.getRowCount(); i++ ) {
							final int row = (int) chunk.getFirstRow() + i;
							// rows of the collection tables are not counted
							chunk.getRowsAffected( i )
									.ifPresent( affected -> assertEquals( expected[row], affected ) );
						}
					} )
			);
			for ( int id : new int[] {1, 2, 3, 99} ) {
				batch.add( row -> row.setParameter( "id", id ) );
			}
			final var result = batch.execute();
			assertEquals( List.of( 0L, 2L ), chunks );
			assertEquals( 4, result.getRowsExecuted() );
			// rows of the collection tables are not counted
			result.getRowsAffected().ifPresent( affected -> assertEquals( 3, affected ) );
			// three statements, each executed for two chunks
			inspector.assertExecutedCount( 3 );
			assertEquals( 6, executions.size() );
		} );
		scope.inTransaction( session -> {
			assertNull( session.find( Article.class, 1 ) );
			assertNull( session.find( Article.class, 3 ) );
			final var four = session.find( Article.class, 4 );
			assertEquals( Set.of( "tag4", "common" ), four.tags );
			assertEquals( Set.of( "author4" ), four.authors );
			assertEquals( 4L, nativeCount( session, "batch_article_tag" ) );
			assertEquals( 2L, nativeCount( session, "batch_article_author" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void polymorphicDelete(SessionFactoryScope scope) {
		final var hql = "delete from " + SHAPE + " where code = :code";
		scope.inTransaction( session -> {
			assertThrows(
					UnbatchableStatementException.class,
					() -> session.createBatch( hql, new Batch.Size( 2 ) )
			);
			final var batch = session.createBatch( hql, new Batch.Size( 2 ), new Batch.JdbcStatementLimit( 2 ) );
			for ( int i = 1; i <= 3; i++ ) {
				final var code = "shape" + i;
				batch.add( row -> row.setParameter( "code", code ) );
			}
			final var result = batch.execute();
			assertEquals( 3, result.getRowsExecuted() );
			result.getRowsAffected().ifPresent( affected -> assertEquals( 6, affected ) );
		} );
		scope.inTransaction( session -> {
			assertNull( session.find( Circle.class, 1 ) );
			assertNull( session.find( Square.class, 3 ) );
			assertNotNull( session.find( Circle.class, 4 ) );
			assertNotNull( session.find( Square.class, 5 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void multiTableStrategy(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var statements = new String[] {
					"update Dog set name = :name, breed = :breed where id = :id",
					"update Animal set name = :name where id = :id",
					"delete from Dog where id = :id",
					"delete from Animal where id = :id",
					"insert into Dog (id, name, breed) values (:id, :name, :breed)",
					// an entity with a secondary table
					"update Product set name = :name, notes = :notes where id = :id",
					"update Product set name = :name where id = :id",
					"delete from Product where id = :id",
					"insert into Product (id, name, notes) values (:id, :name, :notes)"
			};
			for ( var statement : statements ) {
				final var exception = assertThrows(
						UnbatchableStatementException.class,
						() -> session.createBatch(
								statement,
								new Batch.Size( 5 ),
								new Batch.JdbcStatementLimit( 10 )
						),
						statement
				);
				assertEquals( statement, exception.getStatement() );
			}
		} );
	}

	private static long nativeCount(SessionImplementor session, String table) {
		return session.createNativeQuery( "select count(*) from " + table, Long.class ).getSingleResult();
	}

	public interface Shape {
	}

	@Entity(name = "Article")
	@Table(name = "batch_article")
	public static class Article {
		@Id
		Integer id;
		String title;
		@ElementCollection
		@CollectionTable(name = "batch_article_tag")
		Set<String> tags = new HashSet<>();
		@ElementCollection
		@CollectionTable(name = "batch_article_author")
		Set<String> authors = new HashSet<>();
	}

	@Entity(name = "Circle")
	@Table(name = "batch_circle")
	public static class Circle implements Shape {
		@Id
		Integer id;
		String code;
	}

	@Entity(name = "Square")
	@Table(name = "batch_square")
	public static class Square implements Shape {
		@Id
		Integer id;
		String code;
	}

	@Entity(name = "Product")
	@Table(name = "batch_product")
	@SecondaryTable(name = "batch_product_notes")
	public static class Product {
		@Id
		Integer id;
		String name;
		@Column(table = "batch_product_notes")
		String notes;
	}

	@Entity(name = "Animal")
	@Table(name = "batch_animal")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class Animal {
		@Id
		Integer id;
		String name;
	}

	@Entity(name = "Dog")
	@Table(name = "batch_dog")
	public static class Dog extends Animal {
		String breed;
	}
}
