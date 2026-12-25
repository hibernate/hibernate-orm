package org.hibernate.orm.test.function.json;

import java.util.HashMap;
import java.util.List;

import org.hibernate.HibernateException;
import org.hibernate.JDBCException;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.sql.exec.ExecutionException;

import org.hibernate.testing.orm.junit.DialectContext;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Tuple;

import static org.hibernate.orm.test.function.json.JsonTestHelper.assertNoInjection;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * @author Christian Beikov
 */
@DomainModel(annotatedClasses = EntityWithJson.class)
@SessionFactory(useCollectingStatementObserver = true)
@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsJsonQuery.class)
public class JsonQueryTest {

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			EntityWithJson entity = new EntityWithJson();
			entity.setId( 1L );
			entity.getJson().put( "theInt", 1 );
			entity.getJson().put( "theFloat", 0.1 );
			entity.getJson().put( "theString", "abc" );
			entity.getJson().put( "theBoolean", true );
			entity.getJson().put( "theNull", null );
			entity.getJson().put( "theArray", new String[] { "a", "b", "c" } );
			entity.getJson().put( "theObject", new HashMap<>( entity.getJson() ) );
			em.persist(entity);
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testSimple(SessionFactoryScope scope) {
		scope.inSession( em -> {
			//tag::hql-json-query-example[]
			List<Tuple> results = em.createQuery( "select json_query(e.json, '$.theString') from EntityWithJson e", Tuple.class )
					.getResultList();
			//end::hql-json-query-example[]
			assertEquals( 1, results.size() );
		} );
	}

	@Test
	public void testPassing(SessionFactoryScope scope) {
		scope.inSession( em -> {
			//tag::hql-json-query-passing-example[]
			List<Tuple> results = em.createQuery( "select json_query(e.json, '$.theArray[$idx]' passing 1 as idx) from EntityWithJson e", Tuple.class )
					.getResultList();
			//end::hql-json-query-passing-example[]
			assertEquals( 1, results.size() );
		} );
	}

	@Test
	public void testWithWrapper(SessionFactoryScope scope) {
		scope.inSession( em -> {
			//tag::hql-json-query-with-wrapper-example[]
			List<Tuple> results = em.createQuery( "select json_query(e.json, '$.theInt' with wrapper) from EntityWithJson e", Tuple.class )
					.getResultList();
			//end::hql-json-query-with-wrapper-example[]
			assertEquals( 1, results.size() );
		} );
	}

	@Test
	@SkipForDialect(dialectClass = H2Dialect.class, reason = "The H2 emulation maps JSON null to SQL NULL")
	@SkipForDialect(dialectClass = DB2Dialect.class, reason = "DB2 maps JSON null to SQL NULL")
	@SkipForDialect(dialectClass = MySQLDialect.class, matchSubTypes = true, reason = "The MySQL/MariaDB emulation maps JSON null to SQL NULL")
	@SkipForDialect(dialectClass = MariaDBDialect.class, reason = "The MariaDB emulation maps JSON null to SQL NULL")
	@SkipForDialect(dialectClass = CockroachDialect.class, reason = "The CockroachDB emulation wraps missing paths and null documents in [null]")
	@SkipForDialect(dialectClass = SpannerDialect.class, reason = "Spanner's to_json_string maps SQL NULL to JSON null")
	@SkipForDialect(dialectClass = PostgreSQLDialect.class, majorVersion = 17, versionMatchMode = VersionMatchMode.OLDER, reason = "PostgreSQL jsonb_path_query_array emulation returns [] for missing paths")
	public void testWithWrapperNullHandling(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			EntityWithJson nullDoc = new EntityWithJson();
			nullDoc.setId( 2L );
			nullDoc.setJson( null );
			em.persist( nullDoc );
		} );
		scope.inSession( em -> {
			assertNull( em.createQuery( "select json_query(e.json, '$.nonExisting' with wrapper) from EntityWithJson e where e.id = 1", String.class )
					.getSingleResult() );
			assertEquals( "[null]", em.createQuery( "select json_query(e.json, '$.theNull' with wrapper) from EntityWithJson e where e.id = 1", String.class )
					.getSingleResult().replace( " ", "" ) );
			assertNull( em.createQuery( "select json_query(e.json, '$.theInt' with wrapper) from EntityWithJson e where e.id = 2", String.class )
					.getSingleResult() );
		} );
	}

	@Test
	@SkipForDialect(dialectClass = SpannerDialect.class, reason = "Spanner does not support WITH CONDITIONAL WRAPPER")
	@SkipForDialect(dialectClass = DB2Dialect.class, reason = "DB2 wraps JSON objects in an array under WITH CONDITIONAL WRAPPER")
	public void testWithConditionalWrapper(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			EntityWithJson nullDoc = new EntityWithJson();
			nullDoc.setId( 2L );
			nullDoc.setJson( null );
			em.persist( nullDoc );
		} );
		scope.inSession( em -> {
			String intResult = em.createQuery( "select json_query(e.json, '$.theInt' with conditional wrapper) from EntityWithJson e where e.id = 1", String.class )
					.getSingleResult().replace( " ", "" );
			if ( DialectContext.getDialect() instanceof SpannerPostgreSQLDialect ) {
				assertEquals( "[1]", intResult );
			}
			else {
				assertTrue( "[1]".equals( intResult ) || "1".equals( intResult ) );
			}
			assertEquals( "[\"a\",\"b\",\"c\"]", em.createQuery( "select json_query(e.json, '$.theArray' with conditional wrapper) from EntityWithJson e where e.id = 1", String.class )
					.getSingleResult().replace( " ", "" ) );
			String objResult = em.createQuery( "select json_query(e.json, '$.theObject' with conditional wrapper) from EntityWithJson e where e.id = 1", String.class )
					.getSingleResult().trim();
			assertTrue( objResult.startsWith( "{" ) && objResult.endsWith( "}" ) );
			assertNull( em.createQuery( "select json_query(e.json, '$.nonExisting' with conditional wrapper) from EntityWithJson e where e.id = 1", String.class )
					.getSingleResult() );
			assertNull( em.createQuery( "select json_query(e.json, '$.theInt' with conditional wrapper) from EntityWithJson e where e.id = 2", String.class )
					.getSingleResult() );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonFunctionErrorBehavior.class)
	public void testOnError(SessionFactoryScope scope) {
		scope.inSession( em -> {
			try {
				//tag::hql-json-query-on-error-example[]
				em.createQuery( "select json_query('invalidJson', '$.theInt' error on error) from EntityWithJson e")
						.getResultList();
				//end::hql-json-query-on-error-example[]
				fail("error clause should fail because of invalid json document");
			}
			catch ( HibernateException e ) {
				if ( !( e instanceof JDBCException ) && !( e instanceof ExecutionException ) ) {
					throw e;
				}
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonFunctionErrorBehavior.class)
	public void testOnEmpty(SessionFactoryScope scope) {
		scope.inSession( em -> {
			try {
				//tag::hql-json-query-on-empty-example[]
				em.createQuery("select json_query(e.json, '$.nonExisting' error on empty error on error) from EntityWithJson e" )
						.getResultList();
				//end::hql-json-query-on-empty-example[]
				fail("empty clause should fail because of json path doesn't produce results");
			}
			catch ( HibernateException e ) {
				if ( !( e instanceof JDBCException ) && !( e instanceof ExecutionException ) ) {
					throw e;
				}
			}
		} );
	}

	@Test
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = "SQL Server implementation requires parsing the JSON path with our limited parser")
	public void testPathInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, :path) from EntityWithJson e", Tuple.class )
					.setParameter( "path", "$'--" )
					.getResultList();
		} );
	}

	@Test
	public void testPassingInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, '$[$a]' passing :val as a) from EntityWithJson e", Tuple.class )
					.setParameter( "val", "'--" )
					.getResultList();
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonFunctionErrorBehavior.class)
	public void testPassingInjectionError(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, '$[$a]' passing :val as a error on empty) from EntityWithJson e", Tuple.class )
					.setParameter( "val", "'--" )
					.getResultList();
		} );
	}

	@Test
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = "SQL Server implementation requires parsing the JSON path with our limited parser")
	public void testPathPassingInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, :path passing :val as a) from EntityWithJson e", Tuple.class )
					.setParameter( "path", "$'--" )
					.setParameter( "val", "'--" )
					.getResultList();
		} );
	}

	@Test
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = "SQL Server implementation requires parsing the JSON path with our limited parser")
	public void testPathBackslashInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, :path) from EntityWithJson e", Tuple.class )
					.setParameter( "path", "$\\'--" )
					.getResultList();
		} );
	}

	@Test
	public void testPassingBackslashInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, '$[$a]' passing :val as a) from EntityWithJson e", Tuple.class )
					.setParameter( "val", "\\'--" )
					.getResultList();
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonFunctionErrorBehavior.class)
	public void testPassingBackslashInjectionError(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, '$[$a]' passing :val as a error on empty) from EntityWithJson e", Tuple.class )
					.setParameter( "val", "\\'--" )
					.getResultList();
		} );
	}

	@Test
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = "SQL Server implementation requires parsing the JSON path with our limited parser")
	public void testPathPassingBackslashInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_query(e.json, :path passing :val as a) from EntityWithJson e", Tuple.class )
					.setParameter( "path", "$\\'--" )
					.setParameter( "val", "\\'--" )
					.getResultList();
		} );
	}

}
