package org.hibernate.orm.test.collection.bag;

import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;

import org.hibernate.Hibernate;
import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.annotations.QueryCacheLayout;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.annotations.CacheLayout.SHALLOW;
import static org.hibernate.cfg.CacheSettings.USE_QUERY_CACHE;

@DomainModel(annotatedClasses = {
		BagFetchJoinTest.Reference.class,
		BagFetchJoinTest.Owner.class,
		BagFetchJoinTest.Child.class
})
@ServiceRegistry(settings = @Setting(name = USE_QUERY_CACHE, value = "true"))
@SessionFactory(useCollectingStatementObserver = true, generateStatistics = true)
class BagFetchJoinTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new Owner();
			owner.id = 1;
			owner.labels = Set.of( "a", "b" );
			owner.codes = List.of( "c", "c" );
			owner.tags = new ArrayList<>( List.of( "x", "x", "y" ) );
			owner.items = List.of( "p", "p", "q" );
			owner.shallowItems = List.of( "p", "p" );
			owner.points = Set.of( new Point( 1, 1 ), new Point( 2, 2 ) );
			session.persist( owner );
			for ( int i = 1; i <= 2; i++ ) {
				var child = new Child();
				child.id = i;
				child.owner = owner;
				child.points = new HashSet<>( owner.points );
				child.labels = i == 1 ? Set.of( "first", "second" ) : Set.of();
				child.codes = List.of( "c", "c" );
				session.persist( child );
				owner.children.add( child );
				owner.otherChildren.add( child );
				owner.members.add( child );
			}
			owner.members.add( owner.members.get( 0 ) );
			owner.links = owner.members.stream().map( child -> new Link( child, "a" ) ).toList();
			owner.members.get( 1 ).sibling = owner.members.get( 0 );
			for ( int i = 1; i <= 4; i++ ) {
				var reference = new Reference();
				reference.id = i;
				reference.owner = owner;
				session.persist( reference );
				owner.children.get( (i - 1) % 2 ).references.add( reference );
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16186")
	void sharedOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var references = session.createQuery( "from BagReference r join fetch r.owner", Reference.class )
					.getResultList();
			assertThat( references ).hasSize( 4 );
			var owner = references.get( 0 ).owner;
			assertThat( Hibernate.isInitialized( owner.children ) ).isFalse();
			var result = session.createQuery(
					"select distinct r from BagReference r join fetch r.owner o "
							+ "left join fetch o.children where r in (:references)",
					Reference.class
			).setParameter( "references", references ).getResultList();
			assertThat( result ).hasSize( 4 );
			assertThat( Hibernate.isInitialized( owner.children ) ).isTrue();
			assertThat( owner.children ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-10624")
	void sharedOwnerWithJoinTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var result = session.createQuery(
					"from BagReference r left join fetch r.owner o left join fetch o.otherChildren",
					Reference.class
			).getResultList();
			assertThat( result ).hasSize( 4 );
			var owner = session.find( Owner.class, 1 );
			assertThat( Hibernate.isInitialized( owner.otherChildren ) ).isTrue();
			assertThat( owner.otherChildren ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void parallelFetches(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.labels left join fetch o.tags",
					Owner.class
			).getSingleResult();
			assertThat( owner.labels ).containsExactlyInAnyOrder( "a", "b" );
			owner.tags.add( "z" );
		} );
		scope.inTransaction( session -> assertThat( session.find( Owner.class, 1 ).tags )
				.containsExactlyInAnyOrder( "x", "x", "y", "z" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	@Jira("https://hibernate.atlassian.net/browse/HHH-16186")
	void parallelFetchesOfSharedOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var result = session.createQuery(
					"from BagReference r join fetch r.owner o left join fetch o.tags left join fetch o.labels",
					Reference.class
			).getResultList();
			assertThat( result ).hasSize( 4 );
			var owner = result.get( 0 ).owner;
			assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
			assertThat( owner.labels ).containsExactlyInAnyOrder( "a", "b" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void parallelIdBag(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.tags left join fetch o.items",
					Owner.class
			).getSingleResult();
			assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
			assertThat( owner.items ).containsExactlyInAnyOrder( "p", "p", "q" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void cachedIdBag(SessionFactoryScope scope) {
		checkCachedFetch(
				scope,
				"from BagOwner o left join fetch o.items",
				owner -> assertThat( owner.items ).containsExactlyInAnyOrder( "p", "p", "q" )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void shallowParallelIdBag(SessionFactoryScope scope) {
		checkCachedFetch(
				scope,
				"from BagOwner o left join fetch o.tags left join fetch o.shallowItems",
				owner -> {
					assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
					assertThat( owner.shallowItems ).containsExactlyInAnyOrder( "p", "p" );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void parallelIndexedList(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			var observer = scope.getCollectingStatementObserver();
			observer.clear();
			scope.inTransaction( session -> {
				var owner = session.createQuery(
						"from BagOwner o left join fetch o.tags left join fetch o.codes",
						Owner.class
				).setCacheable( true ).getSingleResult();
				assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
				assertThat( owner.codes ).containsExactly( "c", "c" );
			} );
			assertThat( observer.getSqlQueries() ).hasSize( i == 0 ? 1 : 0 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void parallelFetchesInTuple(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var results = session.createQuery(
					"select o, r.id from BagReference r join r.owner o "
							+ "left join fetch o.labels left join fetch o.tags left join fetch o.codes",
					Object[].class
			).getResultList();
			assertThat( results ).extracting( row -> row[1] ).containsExactlyInAnyOrder( 1, 2, 3, 4 );
			var owner = (Owner) results.get( 0 )[0];
			assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
			assertThat( owner.labels ).containsExactlyInAnyOrder( "a", "b" );
			assertThat( owner.codes ).containsExactly( "c", "c" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void initializedEntitySet(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( Owner.class, 1 );
			Hibernate.initialize( owner.references );
			var result = session.createQuery(
					"from BagOwner o left join fetch o.tags left join fetch o.references",
					Owner.class
			).getSingleResult();
			assertThat( result.references ).hasSize( 4 );
			assertThat( result.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void nestedAndParallelFetches(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.children c left join fetch c.labels left join fetch o.labels",
					Owner.class
			).getSingleResult();
			assertThat( owner.children ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 2 );
			assertThat( owner.children ).flatExtracting( Child::getLabels ).containsExactlyInAnyOrder( "first", "second" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void nestedSetWithRepeatedElement(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.members m left join fetch m.labels",
					Owner.class
			).getSingleResult();
			assertThat( owner.members ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 1, 2 );
			assertThat( owner.members ).allSatisfy( child -> {
				assertThat( Hibernate.isInitialized( child.getLabels() ) ).isTrue();
				if ( child.getId() == 1 ) {
					assertThat( child.getLabels() ).containsExactlyInAnyOrder( "first", "second" );
				}
				else {
					assertThat( child.getLabels() ).isEmpty();
				}
			} );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	@Jira("https://hibernate.atlassian.net/browse/HHH-16186")
	void multipleNestedFetchesOfSharedOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var results = session.createQuery(
					"from BagReference r join fetch r.owner o left join fetch o.labels "
							+ "left join fetch o.members m left join fetch m.labels left join fetch m.codes",
					Reference.class
			).getResultList();
			assertThat( results ).hasSize( 4 );
			var owner = results.get( 0 ).owner;
			assertThat( owner.members ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 1, 2 );
			assertThat( owner.labels ).containsExactlyInAnyOrder( "a", "b" );
			assertThat( owner.members ).allSatisfy( child -> {
				assertThat( Hibernate.isInitialized( child.getCodes() ) ).isTrue();
				assertThat( child.getCodes() ).containsExactly( "c", "c" );
			} );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void nestedEntitySet(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			var observer = scope.getCollectingStatementObserver();
			observer.clear();
			scope.inTransaction( session -> {
				var owner = session.createQuery(
						"from BagOwner o left join fetch o.members m left join fetch m.references",
						Owner.class
				).setCacheable( true ).getSingleResult();
				assertThat( owner.members ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 1, 2 );
				assertThat( owner.members ).allSatisfy( child -> {
					assertThat( Hibernate.isInitialized( child.getReferences() ) ).isTrue();
					assertThat( child.getReferences() ).extracting( r -> r.id )
							.containsExactlyInAnyOrder( child.getId(), child.getId() + 2 );
				} );
			} );
			assertThat( observer.getSqlQueries() ).hasSize( i == 0 ? 1 : 0 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void emptySet(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Owner.class, 1 ).labels.clear() );
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.tags left join fetch o.labels",
					Owner.class
			).getSingleResult();
			assertThat( owner.labels ).isEmpty();
			assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void parallelSetBeneathNullToOne(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.tags left join fetch o.childSet c "
							+ "left join fetch c.sibling s left join fetch s.references",
					Owner.class
			).getSingleResult();
			assertThat( owner.childSet ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 2 );
			assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void nestedSetBeneathNullToOne(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.members m left join fetch m.sibling s left join fetch s.references",
					Owner.class
			).getSingleResult();
			assertThat( owner.members ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 1, 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void parallelEmbeddableSet(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.tags left join fetch o.points",
					Owner.class
			).getSingleResult();
			assertThat( owner.points ).containsExactlyInAnyOrder( new Point( 1, 1 ), new Point( 2, 2 ) );
			assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void parallelEmbeddableSetBeneathNullToOne(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createQuery(
					"from BagOwner o left join fetch o.tags left join fetch o.childSet c "
							+ "left join fetch c.sibling s left join fetch s.points",
					Owner.class
			).getSingleResult();
			assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void embeddableBag(SessionFactoryScope scope) {
		checkCachedFetch(
				scope,
				"from BagOwner o left join fetch o.links l left join fetch l.child c left join fetch c.labels",
				owner -> assertThat( owner.links ).extracting( link -> link.child.getId() ).containsExactlyInAnyOrder( 1, 1, 2 )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void shallowParallelSet(SessionFactoryScope scope) {
		checkCachedFetch(
				scope,
				"from BagOwner o left join fetch o.tags left join fetch o.labels",
				owner -> {
					assertThat( owner.tags ).containsExactlyInAnyOrder( "x", "x", "y" );
					assertThat( owner.labels ).containsExactlyInAnyOrder( "a", "b" );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void shallowNestedSet(SessionFactoryScope scope) {
		checkCachedFetch(
				scope,
				"from BagOwner o left join fetch o.members m left join fetch m.labels",
				owner -> assertThat( owner.members ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 1, 2 )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-15547")
	void shallowEntitySet(SessionFactoryScope scope) {
		checkCachedFetch(
				scope,
				"from BagOwner o left join fetch o.members left join fetch o.childSet",
				owner -> {
					assertThat( owner.members ).extracting( Child::getId ).containsExactlyInAnyOrder( 1, 1, 2 );
					assertThat( owner.childSet ).hasSize( 2 );
				}
		);
	}

	private static void checkCachedFetch(
			SessionFactoryScope scope,
			String hql,
			Consumer<Owner> check
	) {
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		for ( int i = 0; i < 2; i++ ) {
			scope.inTransaction( session ->
					check.accept( session.createQuery( hql, Owner.class ).setCacheable( true ).getSingleResult() ) );
			assertThat( statistics.getQueryCacheHitCount() ).isEqualTo( i );
		}
	}

	@Embeddable
	record Link(@ManyToOne Child child, String note) {}

	record ReferenceId(int id, int owner) {}

	@Entity(name = "BagReference")
	@IdClass(ReferenceId.class)
	static class Reference {
		@Id int id;
		@Id @ManyToOne(fetch = LAZY) Owner owner;
	}

	@Entity(name = "BagOwner")
	static class Owner {
		@Id int id;
		@OneToMany(mappedBy = "owner") List<Child> children = new ArrayList<>();
		@OneToMany(mappedBy = "owner") @OrderBy("id") @QueryCacheLayout(layout = SHALLOW) Set<Child> childSet;
		@OneToMany(mappedBy = "owner") Set<Reference> references;
		@OneToMany List<Child> otherChildren = new ArrayList<>();
		@ManyToMany @JoinTable(name = "bag_members") List<Child> members = new ArrayList<>();
		@ElementCollection @QueryCacheLayout(layout = SHALLOW) Set<String> labels;
		@ElementCollection List<Link> links;
		@ElementCollection @OrderBy List<String> tags;
		@ElementCollection
		@CollectionId(column = @Column(name = "item_id"), generator = "increment")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		List<String> items;
		@ElementCollection
		@CollectionId(column = @Column(name = "item_id"), generator = "increment")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		@QueryCacheLayout(layout = SHALLOW)
		List<String> shallowItems;
		@ElementCollection @OrderColumn List<String> codes;
		@ElementCollection Set<Point> points;
	}

	@Entity(name = "BagChild")
	static class Child {
		@Id int id;
		@OneToMany Set<Reference> references = new HashSet<>();
		@ElementCollection Set<Point> points;
		@ElementCollection @QueryCacheLayout(layout = SHALLOW) Set<String> labels;
		@ElementCollection @OrderColumn List<String> codes;
		@ManyToOne(fetch = LAZY) Owner owner;
		@ManyToOne(fetch = LAZY) Child sibling;

		int getId() {
			return id;
		}

		Set<String> getLabels() {
			return labels;
		}

		List<String> getCodes() {
			return codes;
		}

		Set<Reference> getReferences() {
			return references;
		}
	}

	@Embeddable
	record Point(int x, int y) {}
}
