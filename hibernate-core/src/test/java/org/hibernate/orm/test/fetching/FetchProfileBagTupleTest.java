package org.hibernate.orm.test.fetching;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.annotations.FetchProfile;
import org.hibernate.Hibernate;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = { FetchProfileBagTupleTest.Parent.class, FetchProfileBagTupleTest.Child.class })
@SessionFactory(useCollectingStatementInspector = true)
@ServiceRegistry(settings = @Setting(name = "hibernate.cache.use_query_cache", value = "true"))
@JiraKey("HHH-21316")
class FetchProfileBagTupleTest {
	@ParameterizedTest
	@ValueSource(strings = {
			"select c, c.parent from Child c order by c.id",
			"select c, p from Child c join c.parent p order by c.id"
	})
	@RequiresDialectFeature(feature = FetchProfileCollectionQueryTest.SupportsRowNumbering.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21376")
	void testBagOfEntitySharedByResults(String hql, SessionFactoryScope scope) {
		createParentWithChildren( scope );
		try {
			scope.inTransaction( session -> {
				session.enableFetchProfile( "children" );
				var rows = session.createSelectionQuery( hql, Object[].class ).getResultList();
				assertThat( rows ).hasSize( 3 );
				// every child has the same parent, whose children are fetched just once
				for ( var row : rows ) {
					var parent = (Parent) row[1];
					assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
					assertThat( parent.children ).hasSize( 3 );
				}
			} );
		}
		finally {
			scope.dropData();
		}
	}

	private static void createParentWithChildren(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1;
			parent.tags.addAll( List.of( "same", "same", "other" ) );
			session.persist( parent );
			for ( int i = 1; i <= 3; i++ ) {
				var child = new Child();
				child.id = i;
				child.parent = parent;
				parent.children.add( child );
				session.persist( child );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "children", "tags" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "Sybase uses a bulk collection statement")
	void testQueryDuplicatesDoNotMultiplyBagElements(String profile, SessionFactoryScope scope) {
		queryDuplicatesDoNotMultiplyBagElements( profile, scope, false );
	}

	@ParameterizedTest
	@ValueSource(strings = { "children", "tags" })
	@RequiresDialect(SybaseASEDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void testQueryDuplicatesDoNotMultiplyBagElementsOnSybase(String profile, SessionFactoryScope scope) {
		queryDuplicatesDoNotMultiplyBagElements( profile, scope, true );
	}

	private void queryDuplicatesDoNotMultiplyBagElements(
			String profile,
			SessionFactoryScope scope,
			boolean secondaryLoad
	) {
		createParentWithChildren( scope );
		try {
			for ( int execution = 0; execution < 2; execution++ ) {
				final boolean cacheHit = execution > 0;
				scope.inTransaction( session -> {
					session.enableFetchProfile( profile );
					var inspector = scope.getCollectingStatementInspector();
					inspector.clear();
					var rows = session.createQuery(
							"select p, p.id from Parent p join p." + profile + " c", Object[].class )
							.setCacheable( true ).getResultList();
					assertThat( rows ).hasSize( 3 );
					var parent = (Parent) rows.get( 0 )[0];
					if ( profile.equals( "children" ) ) {
						assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
						assertThat( parent.children ).hasSize( 3 );
					}
					else {
						assertThat( Hibernate.isInitialized( parent.tags ) ).isTrue();
						assertThat( parent.tags ).containsExactlyInAnyOrder( "same", "same", "other" );
					}
					// The Sybase query cache holds source rows; its bag is loaded in bulk.
					inspector.assertExecutedCount( ( cacheHit ? 0 : 1 ) + ( secondaryLoad ? 1 : 0 ) );
				} );
			}
		}
		finally {
			scope.dropData();
		}
	}

	@Entity(name = "Parent")
	@FetchProfile(name = "children")
	@FetchProfile(name = "tags")
	static class Parent {
		@Id
		int id;

		@OneToMany(mappedBy = "parent")
		@FetchProfileOverride(profile = "children")
		List<Child> children = new ArrayList<>();

		@ElementCollection
		@FetchProfileOverride(profile = "tags")
		List<String> tags = new ArrayList<>();
	}

	@Entity(name = "Child")
	static class Child {
		@Id
		int id;

		@ManyToOne(fetch = LAZY)
		Parent parent;
	}
}
