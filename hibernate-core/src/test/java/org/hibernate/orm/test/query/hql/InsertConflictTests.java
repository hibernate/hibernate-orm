package org.hibernate.orm.test.query.hql;

import java.time.LocalDate;

import org.hibernate.community.dialect.GaussDBDialect;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaConflictClause;
import org.hibernate.query.criteria.JpaCriteriaInsertValues;

import org.hibernate.testing.orm.domain.StandardDomainModel;
import org.hibernate.testing.orm.domain.contacts.Contact;
import org.hibernate.testing.orm.domain.contacts.Contact.Name;
import org.hibernate.testing.orm.domain.gambit.BasicEntity;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ServiceRegistry
@DomainModel(standardModels = { StandardDomainModel.GAMBIT, StandardDomainModel.CONTACTS })
@SessionFactory
@JiraKey("HHH-17506")
public class InsertConflictTests {

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					session.persist( new Contact(
							1,
							new Name( "A", "B" ),
							Contact.Gender.FEMALE,
							LocalDate.of( 2000, 1, 1 )
					) );
					session.persist( new BasicEntity( 1, "data" ) );
				}
		);
	}

	@AfterEach
	public void cleanupData(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	@SkipForDialect( dialectClass = SpannerPostgreSQLDialect.class,
			reason = "ON CONFLICT clause with empty conflict target in INSERT statement is not supported")
	@SkipForDialect( dialectClass = SpannerDialect.class, reason = "UNIMPLEMENTED: ON CONFLICT clause with empty conflict target in INSERT statement is not supported in Emulator")
	public void testOnConflictDoNothing(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					int updated = session.createMutationQuery(
							"insert into BasicEntity (id, data) " +
							"values (1, 'John') " +
							"on conflict do nothing"
					).executeUpdate();
					final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
					if ( dialect instanceof MySQLDialect
							|| dialect instanceof GaussDBDialect g && g.isMMode() ) {
						// Since JDBC set the MySQL CLIENT_FOUND_ROWS flag, the updated count is 1 even if values didn't change
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						// GaussDB M mode emulates `on conflict do nothing` via `on duplicate key update
						// id=values(id)`, which likewise reports 1 affected row for a conflicting row.
						assertEquals( 1, updated );
					}
					else {
						// GaussDB A mode renders `on duplicate key update nothing`, which reports
						// 0 affected rows for a conflicting row like PostgreSQL does.
						assertEquals( 0, updated );
					}
					final BasicEntity basicEntity = session.find( BasicEntity.class, 1 );
					assertEquals( "data", basicEntity.getData() );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20826")
	public void testOnConflictDoNothingTarget(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					int updated = session.createMutationQuery(
							"insert into BasicEntity (id, data) " +
							"values (1, 'John') " +
							"on conflict(id) do nothing"
					).executeUpdate();
					if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof MySQLDialect ) {
						// Since JDBC set the MySQL CLIENT_FOUND_ROWS flag, the updated count is 1 even if values didn't change
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof SybaseASEDialect ) {
						// Sybase seems to report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof GaussDBDialect g && g.isMMode() ) {
						// GaussDB M mode emulates `on conflict(id) do nothing` via
						// `on duplicate key update id=values(id)`, which reports 1 affected row
						// for a conflicting row (probe-verified); A mode renders
						// `on duplicate key update nothing` and reports 0 like PostgreSQL.
						assertEquals( 1, updated );
					}
					else {
						assertEquals( 0, updated );
					}
					final BasicEntity basicEntity = session.find( BasicEntity.class, 1 );
					assertEquals( "data", basicEntity.getData() );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	public void testOnConflictDoUpdate(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					//tag::hql-insert-conflict-example[]
					int updated = session.createMutationQuery(
							"insert into BasicEntity (id, data) " +
									"values (1, 'John') " +
									"on conflict(id) do update " +
									"set data = excluded.data"
					).executeUpdate();
					//end::hql-insert-conflict-example[]
					if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof MySQLDialect ) {
						// Strange MySQL returns 2 if the conflict action updates a row
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						assertEquals( 2, updated );
					}
					else {
						assertEquals( 1, updated );
					}
					final BasicEntity basicEntity = session.find( BasicEntity.class, 1 );
					assertEquals( "John", basicEntity.getData() );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	public void testOnConflictDoUpdateWithExistingValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var upsert = session.createMutationQuery(
					"insert into BasicEntity (id, data) values (:id, :data)"
							+ " on conflict(id) do update set data = coalesce(data, excluded.data)"
			);
			upsert.setParameter( "id", 1 ).setParameter( "data", "John" ).executeUpdate();
			upsert.setParameter( "id", 2 ).setParameter( "data", "Jane" ).executeUpdate();
			upsert.setParameter( "id", 2 ).setParameter( "data", "Doe" ).executeUpdate();
		} );
		scope.inTransaction( session -> {
			assertEquals( "data", session.find( BasicEntity.class, 1 ).getData() );
			assertEquals( "Jane", session.find( BasicEntity.class, 2 ).getData() );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner does not support predicates (WHERE clause) in conflict clauses")
	public void testOnConflictDoUpdateWithWhere(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					int updated = session.createMutationQuery(
							"insert into BasicEntity (id, data) " +
									"values (1, 'John') " +
									"on conflict(id) do update " +
									"set data = excluded.data " +
									"where id > 1"
					).executeUpdate();
					if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof MySQLDialect ) {
						// Since JDBC set the MySQL CLIENT_FOUND_ROWS flag, the updated count is 1 even if values didn't change
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof SybaseASEDialect ) {
						// Sybase seems to report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof GaussDBDialect ) {
						// GaussDB seems to report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof InformixDialect ) {
						// Informix emulates additional predicate by wrapping update assignments with case expressions
						// which will then report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else {
						assertEquals( 0, updated );
					}
					final BasicEntity basicEntity = session.find( BasicEntity.class, 1 );
					assertEquals( "data", basicEntity.getData() );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner does not support predicates (WHERE clause) in conflict clauses")
	public void testOnConflictDoUpdateWithWhereCriteria(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					final HibernateCriteriaBuilder cb = session.getCriteriaBuilder();
					final JpaCriteriaInsertValues<BasicEntity> insert = cb.createCriteriaInsertValues( BasicEntity.class );
					insert.setInsertionTargetPaths(
							insert.getTarget().get( "id" ),
							insert.getTarget().get( "data" )
					);
					insert.values( cb.values( cb.value( 1 ), cb.value( "John" ) ) );
					final JpaConflictClause<BasicEntity> conflictClause = insert.onConflict();
					conflictClause.conflictOnConstraintPaths( insert.getTarget().get( "id" ) )
							.onConflictDoUpdate()
							.set( "data", conflictClause.getExcludedRoot().get( "data" ) )
							.where( cb.gt( insert.getTarget().get( "id" ), 1 ) );
					int updated = session.createMutationQuery( insert ).executeUpdate();
					if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof MySQLDialect ) {
						// Since JDBC set the MySQL CLIENT_FOUND_ROWS flag, the updated count is 1 even if values didn't change
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof SybaseASEDialect ) {
						// Sybase seems to report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof GaussDBDialect ) {
						// GaussDB seems to report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof InformixDialect ) {
						// Informix emulates additional predicate by wrapping update assignments with case expressions
						// which will then report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else {
						assertEquals( 0, updated );
					}
					final BasicEntity basicEntity = session.find( BasicEntity.class, 1 );
					assertEquals( "data", basicEntity.getData() );
				}
		);
	}

	@Test
	@SkipForDialect( dialectClass = SpannerDialect.class,
			reason = "Cloud Spanner does not support ON CONFLICT clauses for INSERT ... SELECT statements")
	@SkipForDialect( dialectClass = SpannerPostgreSQLDialect.class,
			reason = "ON CONFLICT clause with empty conflict target in INSERT statement is not supported")
	// GaussDB A mode cannot emulate the DO NOTHING part for the secondary table contact_supp,
	// which has only the PK column: A mode does not support ON CONFLICT and its ON DUPLICATE
	// KEY UPDATE rejects updating key columns (probe-verified), so the DO NOTHING part of the
	// secondary table insert cannot be rendered. M mode allows updating key columns.
	@RequiresDialectFeature(feature = DialectFeatureChecks.NotGaussDBAMode.class)
	public void testOnConflictDoNothingMultiTable(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					int updated = session.createMutationQuery(
							"insert into Contact (id, name) " +
									"values (1, ('John', 'Doe')) " +
									"on conflict do nothing"
					).executeUpdate();
					final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
					if ( dialect instanceof MySQLDialect
							|| dialect instanceof GaussDBDialect ) {
						// Since JDBC set the MySQL CLIENT_FOUND_ROWS flag, the updated count is 1 even if values didn't change
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						// GaussDB emulates `on conflict do nothing` via `on duplicate key update col=col`
						// (in A mode on a non-key column), which also returns 1 on a conflicting row.
						assertEquals( 1, updated );
					}
					else {
						assertEquals( 0, updated );
					}
					final Contact contact = session.find( Contact.class, 1 );
					assertEquals( "A", contact.getName().getFirst() );
					assertEquals( "B", contact.getName().getLast() );
					assertEquals( Contact.Gender.FEMALE, contact.getGender() );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	@SkipForDialect( dialectClass = SpannerDialect.class,
			reason = "Cloud Spanner does not support ON CONFLICT clauses for INSERT ... SELECT statements")
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "MERGE into a table that has a self-referential FK does not work")
	// GaussDB A mode cannot emulate the DO NOTHING part for the secondary table contact_supp,
	// which has only the PK column (see testOnConflictDoNothingMultiTable).
	@RequiresDialectFeature(feature = DialectFeatureChecks.NotGaussDBAMode.class)
	public void testOnConflictDoUpdateMultiTable(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					int updated = session.createMutationQuery(
							"insert into Contact (id, name, gender) " +
									"values (1, ('John', 'Doe'), MALE) " +
									"on conflict(id) do update " +
									"set name = excluded.name, gender = excluded.gender"
					).executeUpdate();
					if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof MySQLDialect ) {
						// Strange MySQL returns 2 if the conflict action updates a row
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						assertEquals( 2, updated );
					}
					else {
						assertEquals( 1, updated );
					}
					final Contact contact = session.find( Contact.class, 1 );
					assertEquals( "John", contact.getName().getFirst() );
					assertEquals( "Doe", contact.getName().getLast() );
					assertEquals( Contact.Gender.MALE, contact.getGender() );
				}
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	@SkipForDialect( dialectClass = SpannerDialect.class,
			reason = "Cloud Spanner does not support ON CONFLICT clauses for INSERT ... SELECT statements")
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "MERGE into a table that has a self-referential FK does not work")
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner does not support predicates (WHERE clause) in conflict clauses")
	// GaussDB A mode cannot emulate the DO NOTHING part for the secondary table contact_supp,
	// which has only the PK column (see testOnConflictDoNothingMultiTable).
	@RequiresDialectFeature(feature = DialectFeatureChecks.NotGaussDBAMode.class)
	public void testOnConflictDoUpdateWithWhereMultiTable(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					int updated = session.createMutationQuery(
							"insert into Contact (id, name, gender) " +
									"values (1, ('John', 'Doe'), FEMALE) " +
									"on conflict(id) do update " +
									"set name = excluded.name, gender = excluded.gender " +
									"where id > 1"
					).executeUpdate();
					if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof MySQLDialect ) {
						// Since JDBC set the MySQL CLIENT_FOUND_ROWS flag, the updated count is 1 even if values didn't change
						// Also see https://dev.mysql.com/doc/refman/8.0/en/insert-on-duplicate.html
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof SybaseASEDialect ) {
						// Sybase seems to report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof GaussDBDialect ) {
						// GaussDB seems to report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof InformixDialect ) {
						// Informix emulates additional predicate by wrapping update assignments with case expressions
						// which will then report all matched rows as affected and ignores additional predicates
						assertEquals( 1, updated );
					}
					else {
						assertEquals( 0, updated );
					}
					final Contact contact = session.find( Contact.class, 1 );
					assertEquals( "A", contact.getName().getFirst() );
					assertEquals( "B", contact.getName().getLast() );
					assertEquals( Contact.Gender.FEMALE, contact.getGender() );
				}
		);
	}
}
