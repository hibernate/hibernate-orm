package org.hibernate.orm.test.fetching;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.FetchSettings.MAX_FETCH_DEPTH;

@DomainModel(annotatedClasses = {
		FetchProfileCollectionQueryTest.Parent.class,
		FetchProfileCollectionQueryTest.Child.class
})
@ServiceRegistry(settings = @Setting(name = MAX_FETCH_DEPTH, value = "0"))
@SessionFactory(useCollectingStatementObserver = true, generateStatistics = true)
@JiraKey("HHH-21314")
class FetchProfilePaginationMaxDepthTest {
	@Test
	void testMaximumFetchDepth(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 1; i <= 2; i++ ) {
				var parent = new FetchProfileCollectionQueryTest.Parent();
				parent.id = i;
				session.persist( parent );
			}
		} );
		try {
			scope.inTransaction( session -> {
				session.enableFetchProfile( "eager" );
				var observer = scope.getCollectingStatementObserver();
				observer.clear();
				final var statistics = scope.getSessionFactory().getStatistics();
				statistics.clear();
				var parents = session.createQuery( "from Parent p order by p.id",
						FetchProfileCollectionQueryTest.Parent.class )
						.setFirstResult( 1 ).setMaxResults( 1 ).getResultList();
				assertThat( parents ).extracting( p -> p.id ).containsExactly( 2 );
				assertThat( parents.get( 0 ).children ).isEmpty();
				observer.assertQuery( 0 ).doesNotContain( " join " );
				assertThat( statistics.getEntityLoadCount() ).isEqualTo( 1 );
			} );
		}
		finally {
			scope.dropData();
		}
	}
}
