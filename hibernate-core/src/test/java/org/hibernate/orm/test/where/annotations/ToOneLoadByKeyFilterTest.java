package org.hibernate.orm.test.where.annotations;

import org.hibernate.Hibernate;
import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		ToOneLoadByKeyFilterTest.Owner.class,
		ToOneLoadByKeyFilterTest.AnyOwner.class,
		ToOneLoadByKeyFilterTest.TargetWithLoadFilter.class,
		ToOneLoadByKeyFilterTest.TargetWithoutLoadFilter.class
})
@SessionFactory
class ToOneLoadByKeyFilterTest {
	@BeforeAll
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var withLoadFilter = new TargetWithLoadFilter();
			withLoadFilter.id = 1L;
			withLoadFilter.name = "with load filter";
			var withoutLoadFilter = new TargetWithoutLoadFilter();
			withoutLoadFilter.id = 1L;
			withoutLoadFilter.name = "without load filter";
			var owner = new Owner();
			owner.id = 1L;
			owner.withLoadFilter = withLoadFilter;
			owner.withoutLoadFilter = withoutLoadFilter;
			session.persist( withLoadFilter );
			session.persist( withoutLoadFilter );
			session.persist( owner );
			var firstAnyOwner = new AnyOwner();
			firstAnyOwner.id = 1L;
			firstAnyOwner.target = withLoadFilter;
			var secondAnyOwner = new AnyOwner();
			secondAnyOwner.id = 2L;
			secondAnyOwner.target = withoutLoadFilter;
			session.persist( firstAnyOwner );
			session.persist( secondAnyOwner );
		} );
	}

	@AfterAll
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@CsvSource({ "find,false", "find,true", "fetch,false", "fetch,true" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21338")
	void associationLoadingIgnoresQueryOnlyFilter(
			String loading,
			boolean enableLoadFilter,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			session.enableFilter( "queryOnly" );
			if ( enableLoadFilter ) {
				session.enableFilter( "byKey" );
			}
			var owner = loading.equals( "find" )
					? session.find( Owner.class, 1L )
					: session.createQuery(
							"from FilterOwner o left join fetch o.withLoadFilter left join fetch o.withoutLoadFilter",
							Owner.class
					).getSingleResult();
			assertThat( owner.withLoadFilter ).isNotNull();
			assertThat( owner.withoutLoadFilter ).isNotNull();
			assertThat( Hibernate.unproxy( owner.withLoadFilter, TargetWithLoadFilter.class ).id ).isEqualTo( 1L );
			assertThat( Hibernate.unproxy( owner.withoutLoadFilter, TargetWithoutLoadFilter.class ).id ).isEqualTo( 1L );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21338")
	void associationJoinsIgnoreQueryOnlyFilter(boolean enableLoadFilter, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "queryOnly" );
			if ( enableLoadFilter ) {
				session.enableFilter( "byKey" );
			}
			var names = session.createQuery(
					"select a.name, b.name from FilterOwner o left join o.withLoadFilter a left join o.withoutLoadFilter b",
					Object[].class
			).getSingleResult();
			assertThat( names ).containsExactly( "with load filter", "without load filter" );
		} );
	}

	@ParameterizedTest
	@CsvSource({ "find,false", "find,true", "fetch,false", "fetch,true" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21338")
	void anyAssociationLoadingIgnoresQueryOnlyFilter(
			String loading,
			boolean enableLoadFilter,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			session.enableFilter( "queryOnly" );
			if ( enableLoadFilter ) {
				session.enableFilter( "byKey" );
			}
			for ( long id = 1; id <= 2; id++ ) {
				var owner = loading.equals( "find" )
						? session.find( AnyOwner.class, id )
						: session.createQuery(
								"from AnyFilterOwner o left join fetch o.target where o.id = :id",
								AnyOwner.class
						).setParameter( "id", id ).getSingleResult();
				assertThat( owner.target ).isNotNull();
				assertThat( owner.target.getName() ).isEqualTo( id == 1 ? "with load filter" : "without load filter" );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21338")
	void entityQueriesStillApplyQueryOnlyFilter(boolean enableLoadFilter, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "queryOnly" );
			if ( enableLoadFilter ) {
				session.enableFilter( "byKey" );
			}
			assertThat( session.createQuery( "from TargetWithLoadFilter", TargetWithLoadFilter.class ).getResultList() )
					.isEmpty();
			assertThat( session.createQuery( "from TargetWithoutLoadFilter", TargetWithoutLoadFilter.class ).getResultList() )
					.isEmpty();
		} );
	}

	@Entity(name = "TargetWithLoadFilter")
	@FilterDef(name = "queryOnly", defaultCondition = "1=0")
	@FilterDef(name = "byKey", defaultCondition = "1=1", applyToLoadByKey = true)
	@Filter(name = "queryOnly")
	@Filter(name = "byKey")
	static class TargetWithLoadFilter implements NamedTarget {
		@Id
		Long id;
		String name;

		@Override
		public String getName() {
			return name;
		}
	}

	@Entity(name = "TargetWithoutLoadFilter")
	@Filter(name = "queryOnly")
	static class TargetWithoutLoadFilter implements NamedTarget {
		@Id
		Long id;
		String name;

		@Override
		public String getName() {
			return name;
		}
	}

	interface NamedTarget {
		String getName();
	}

	@Entity(name = "AnyFilterOwner")
	static class AnyOwner {
		@Id
		Long id;
		@Any(fetch = FetchType.LAZY)
		@AnyKeyJavaClass(Long.class)
		@JoinColumn(name = "target_id")
		@Column(name = "target_type")
		@AnyDiscriminatorValue(discriminator = "with", entity = TargetWithLoadFilter.class)
		@AnyDiscriminatorValue(discriminator = "without", entity = TargetWithoutLoadFilter.class)
		NamedTarget target;
	}

	@Entity(name = "FilterOwner")
	static class Owner {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		TargetWithLoadFilter withLoadFilter;
		@ManyToOne(fetch = FetchType.LAZY)
		TargetWithoutLoadFilter withoutLoadFilter;
	}
}
