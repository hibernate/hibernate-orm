package org.hibernate.orm.test.fetching;

import org.hibernate.HibernateException;
import org.hibernate.query.internal.SelectionQueryImpl;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH;

@DomainModel(annotatedClasses = {
		FetchProfileCollectionQueryTest.Parent.class,
		FetchProfileCollectionQueryTest.Child.class
})
@ServiceRegistry(settings = @Setting(name = FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH, value = "true"))
@SessionFactory(useCollectingStatementObserver = true)
@JiraKey("HHH-21314")
class FetchProfilePaginationFailureTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21372")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void testPaginationFallbackFailure(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			// an operand with a limit of its own is not paginated in a derived table
			assertThatThrownBy( () -> session.createQuery(
					"(from Parent p where p.id = 1 order by p.id limit 1) union all (from Parent p where p.id = 1)",
					FetchProfileCollectionQueryTest.Parent.class ).setMaxResults( 1 ).getResultList() )
					.isInstanceOf( HibernateException.class )
					.hasMessageContaining( FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void testSqlPaginationDoesNotFail(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager" );
			var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertThat( session.createQuery( "from Parent p order by p.id",
					FetchProfileCollectionQueryTest.Parent.class ).setMaxResults( 1 ).getResultList() ).isEmpty();
			observer.assertQuery( 0 ).contains( "from (select" );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "lazy", "select", "subselect" })
	void testNonJoinProfileDoesNotFail(String profile, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( profile );
			var query = (SelectionQueryImpl<FetchProfileCollectionQueryTest.Parent>) session.createQuery(
					"(from Parent p where p.id = 1 union all from Parent p where p.id = 1) order by 1",
					FetchProfileCollectionQueryTest.Parent.class );
			// The ordering must apply to the whole union, not just its second query.
			assertThat( query.getSqmStatement().getQueryPart().getSortSpecifications() ).hasSize( 1 );
			assertThat( query.setMaxResults( 1 ).getResultList() ).isEmpty();
		} );
	}

}
