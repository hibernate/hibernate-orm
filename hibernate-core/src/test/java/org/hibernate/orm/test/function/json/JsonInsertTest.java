package org.hibernate.orm.test.function.json;

import jakarta.persistence.Tuple;
import org.hibernate.QueryException;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.orm.domain.StandardDomainModel;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.orm.test.function.json.JsonTestHelper.assertNoInjection;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Christian Beikov
 */
@DomainModel(standardModels = StandardDomainModel.GAMBIT, annotatedClasses = EntityWithJson.class)
@SessionFactory(useCollectingStatementObserver = true)
@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsJsonInsert.class)
public class JsonInsertTest {

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testSimple(SessionFactoryScope scope) {
		scope.inSession( em -> {
			//tag::hql-json-insert-example[]
			em.createQuery( "select json_insert('{\"a\":1}', '$.b', 2)" ).getResultList();
			//end::hql-json-insert-example[]
		} );
	}

	@Test
	@RequiresDialect(SpannerPostgreSQLDialect.class)
	public void testNullValueAndEntityColumn(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			EntityWithJson e1 = new EntityWithJson();
			e1.setId( 1L );
			e1.getJson().put( "a", 1 );
			em.persist( e1 );

			EntityWithJson e2 = new EntityWithJson();
			e2.setId( 2L );
			e2.setJson( null );
			em.persist( e2 );
		} );
		scope.inSession( em -> {
			String nullLiteralResult = em.createQuery(
					"select json_insert('{\"a\":1}', '$.b', null)",
					String.class
			).getSingleResult();
			assertNotNull( nullLiteralResult );
			assertTrue( nullLiteralResult.contains( "\"b\": null" ) || nullLiteralResult.contains( "\"b\":null" ) );

			String typedNullParamResult = em.createQuery(
					"select json_insert('{\"a\":1}', '$.b', :val)",
					String.class
			).setParameter( "val", (String) null, String.class ).getSingleResult();
			assertNotNull( typedNullParamResult );
			assertTrue( typedNullParamResult.contains( "\"b\": null" ) || typedNullParamResult.contains( "\"b\":null" ) );

			String entityInsertResult = em.createQuery(
					"select json_insert(e.json, '$.b', 'val') from EntityWithJson e where e.id = 1",
					String.class
			).getSingleResult();
			assertNotNull( entityInsertResult );
			assertTrue( entityInsertResult.contains( "\"a\": 1" ) || entityInsertResult.contains( "\"a\":1" ) );
			assertTrue( entityInsertResult.contains( "\"b\": \"val\"" ) || entityInsertResult.contains( "\"b\":\"val\"" ) );

			String entityNullParamResult = em.createQuery(
					"select json_insert(e.json, '$.b', :val) from EntityWithJson e where e.id = 1",
					String.class
			).setParameter( "val", (String) null, String.class ).getSingleResult();
			assertNotNull( entityNullParamResult );
			assertTrue( entityNullParamResult.contains( "\"a\": 1" ) || entityNullParamResult.contains( "\"a\":1" ) );
			assertTrue( entityNullParamResult.contains( "\"b\": null" ) || entityNullParamResult.contains( "\"b\":null" ) );

			String nullDocResult = em.createQuery(
					"select json_insert(e.json, '$.b', 2) from EntityWithJson e where e.id = 2",
					String.class
			).getSingleResult();
			assertNull( nullDocResult );
		} );
	}

	@Test
	@RequiresDialect(SpannerPostgreSQLDialect.class)
	public void testEmptyPathRejected(SessionFactoryScope scope) {
		scope.inSession( em -> {
			assertThrows( QueryException.class, () ->
					em.createQuery( "select json_insert('{\"a\":1}', :path, 1)", String.class )
							.setParameter( "path", "" )
							.getResultList()
			);
		} );
	}

	@Test
	public void testPathInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_insert('{\"a\":1}', :path, 1)", Tuple.class )
					.setParameter( "path", "$'--" )
					.getResultList();
		} );
	}

	@Test
	public void testPathBackslashInjection(SessionFactoryScope scope) {
		assertNoInjection( scope, em -> {
			em.createQuery( "select json_insert('{\"a\":1}', :path, 1)", Tuple.class )
					.setParameter( "path", "$\\'--" )
					.getResultList();
		} );
	}

}
