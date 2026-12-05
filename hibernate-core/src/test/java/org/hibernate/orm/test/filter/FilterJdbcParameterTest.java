package org.hibernate.orm.test.filter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.LockOptions;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.LoaderSelectBuilder;
import org.hibernate.loader.ast.internal.SingleIdLoadPlan;
import org.hibernate.query.sqm.internal.SqmInterpretationsKey;
import org.hibernate.query.sqm.spi.InterpretationsKeySource;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.type.YesNoConverter;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.Hibernate.isInitialized;

@DomainModel(annotatedClasses = FilterJdbcParameterTest.Person.class)
@SessionFactory(generateStatistics = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-21021")
class FilterJdbcParameterTest {
	private static final String QUERY = "select p.name from FilterParameterPerson p order by p.name";

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var john = new Person( 1L, "John", true );
			john.aliases.addAll( List.of( "Johnny", "Jon" ) );
			session.persist( john );
			var jack = new Person( 2L, "Jack", false );
			jack.aliases.addAll( List.of( "Jackie", "J" ) );
			session.persist( jack );
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@BeforeEach
	void clearQueryPlanCache(SessionFactoryScope scope) {
		scope.getSessionFactory().getQueryEngine().getInterpretationCache().close();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void queryPlansReuseScalarParameters(boolean stateless, SessionFactoryScope scope) {
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.name" ).setParameter( "value", "John" ),
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.name" ).setParameter( "value", "Jack" ),
				true,
				"Jack"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.name" ).setParameter( "value", null ),
				true
		);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void queryPlansDistinguishListSizesAndScalars(boolean stateless, SessionFactoryScope scope) {
		var names = new ArrayList<>( List.of( "John", "missing" ) );
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.names" ).setParameterList( "value", names ),
				false,
				"John"
		);

		// Change the caller's collection after closing the session which populated the cache.
		names.add( "Jack" );
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.names" ).setParameterList( "value", names ),
				false,
				"Jack",
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.names" )
						.setParameterList( "value", new LinkedHashSet<>( List.of( "missing", "Jack" ) ) ),
				true,
				"Jack"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.names" ).setParameterList( "value", List.of( "John" ) ),
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.names" ).setParameterList( "value", new String[] { "Jack" } ),
				true,
				"Jack"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.names" ).setParameter( "value", "John" ),
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.names" ).setParameter( "value", "Jack" ),
				true,
				"Jack"
		);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void parameterListCopiesCallerCollection(boolean stateless, SessionFactoryScope scope) {
		inTransaction( stateless, scope, session -> {
			var names = new LinkedHashSet<>( List.of( "John", "missing" ) );
			names.add( null );
			var filter = session.enableFilter( "person.names" ).setParameterList( "value", names );
			names.clear();
			names.add( "Jack" );

			assertThat( session.createSelectionQuery( QUERY, String.class ).getResultList() ).containsExactly( "John" );
			var values = (List<?>) filter.getParameterValue( "value" );
			assertThatThrownBy( values::clear ).isInstanceOf( UnsupportedOperationException.class );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void parameterListCopiesCallerArray(boolean stateless, SessionFactoryScope scope) {
		inTransaction( stateless, scope, session -> {
			var names = new String[] { "John", null };
			session.enableFilter( "person.names" ).setParameterList( "value", names );
			names[0] = "Jack";

			assertThat( session.createSelectionQuery( QUERY, String.class ).getResultList() ).containsExactly( "John" );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void queryPlansDistinguishEnabledFilters(boolean stateless, SessionFactoryScope scope) {
		assertQueryPlan(
				stateless,
				scope,
				session -> {},
				false,
				"Jack",
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.name" ).setParameter( "value", "John" ),
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> {
					session.enableFilter( "person.name" ).setParameter( "value", "John" );
					session.enableFilter( "person.active" ).setParameter( "value", true );
				},
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> {
					session.enableFilter( "person.active" ).setParameter( "value", false );
					session.enableFilter( "person.name" ).setParameter( "value", "Jack" );
				},
				true,
				"Jack"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.activeOnly" ),
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.activeOnly" ),
				true,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> {},
				true,
				"Jack",
				"John"
		);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void queryPlansDistinguishEachParameterSize(boolean stateless, SessionFactoryScope scope) {
		assertQueryPlan(
				stateless,
				scope,
				session -> {
					session.enableFilter( "person.namesWithExclusions" )
							.setParameterList( "included", List.of( "John", "Jack" ) )
							.setParameterList( "excluded", List.of( "missing" ) );
				},
				false,
				"Jack",
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> {
					session.enableFilter( "person.namesWithExclusions" )
							.setParameterList( "included", List.of( "John" ) )
							.setParameterList( "excluded", List.of( "missing", "Jack" ) );
				},
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> {
					session.enableFilter( "person.namesWithExclusions" )
							.setParameterList( "included", List.of( "John", "Jack" ) )
							.setParameterList( "excluded", List.of( "John" ) );
				},
				true,
				"Jack"
		);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void queryPlansUseResolvedListSizes(boolean stateless, SessionFactoryScope scope) {
		try {
			NamesResolver.VALUE.set( List.of( "John", "missing" ) );
			assertQueryPlan(
					stateless,
					scope,
					session -> session.enableFilter( "person.resolvedNames" ),
					false,
					"John"
			);
			var names = List.of( "Jack", "missing" );
			NamesResolver.VALUE.set( names::iterator );
			assertQueryPlan(
					stateless,
					scope,
					session -> session.enableFilter( "person.resolvedNames" ),
					true,
					"Jack"
			);
			NamesResolver.VALUE.set( List.of( "John" ) );
			assertQueryPlan(
					stateless,
					scope,
					session -> session.enableFilter( "person.resolvedNames" ),
					false,
					"John"
			);
		}
		finally {
			NamesResolver.VALUE.remove();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void queryPlansTreatMappedCollectionsAsScalars(boolean stateless, SessionFactoryScope scope) {
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.convertedNames" ).setParameter( "value", List.of( "John" ) ),
				false,
				"John"
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.convertedNames" ).setParameter( "value", List.of( "Jack", "John" ) ),
				true
		);
		assertQueryPlan(
				stateless,
				scope,
				session -> session.enableFilter( "person.convertedNames" ).setParameter( "value", List.of( "Jack" ) ),
				true,
				"Jack"
		);
	}

	@Test
	void queryPlanKeysDistinguishEmptyLists(SessionFactoryScope scope) {
		var emptyListKey = scope.fromSession( session -> {
			session.enableFilter( "person.names" ).setParameterList( "value", List.of() );
			return queryPlanKey( session );
		} );
		var singletonListKey = scope.fromSession( session -> {
			session.enableFilter( "person.names" ).setParameterList( "value", List.of( "John" ) );
			return queryPlanKey( session );
		} );
		var scalarKey = scope.fromSession( session -> {
			session.enableFilter( "person.names" ).setParameter( "value", null );
			return queryPlanKey( session );
		} );
		assertThat( emptyListKey ).isNotNull().isNotEqualTo( singletonListKey ).isNotEqualTo( scalarKey );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void queryPlanCachingCanBeDisabledWithFilters(boolean stateless, SessionFactoryScope scope) {
		for ( var name : List.of( "John", "Jack" ) ) {
			inTransaction( stateless, scope, session -> {
				session.enableFilter( "person.name" ).setParameter( "value", name );
				assertThat( session.createSelectionQuery( QUERY, String.class )
						.setQueryPlanCacheable( false ).getResultList() ).containsExactly( name );
			} );
		}
		assertThat( scope.getSessionFactory().getQueryEngine().getInterpretationCache().getNumberOfCachedQueryPlans() )
				.isZero();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void subselectUsesOriginalParameterListSize(boolean grow, SessionFactoryScope scope) {
		var hql = "from FilterParameterPerson p order by p.id";
		var names = new ArrayList<>( List.of( "John", "Jack" ) );
		scope.inSession( session -> {
			session.enableFilter( "person.names" ).setParameterList( "value", names );
			assertThat( session.createQuery( hql, Person.class ).list() )
					.extracting( person -> person.name ).containsExactly( "John", "Jack" );
		} );

		// The session that populated the cache has closed; only the caller's collection changes.
		if ( grow ) {
			names.add( "missing" );
		}
		else {
			names.remove( 1 );
		}

		scope.inSession( session -> {
			session.enableFilter( "person.names" ).setParameterList( "value", List.of( "Jack", "John" ) );
			var query = session.createQuery( hql, Person.class );
			var statistics = scope.getSessionFactory().getStatistics();
			statistics.clear();
			var people = query.list();
			assertThat( statistics.getQueryPlanCacheHitCount() ).isEqualTo( 1 );
			assertThat( statistics.getQueryPlanCacheMissCount() ).isZero();
			assertThat( people ).extracting( person -> person.name ).containsExactly( "John", "Jack" );
			assertThat( isInitialized( people.get( 0 ).aliases ) ).isFalse();
			assertThat( isInitialized( people.get( 1 ).aliases ) ).isFalse();
			assertThat( people.get( 0 ).aliases ).containsExactlyInAnyOrder( "Johnny", "Jon" );
			assertThat( isInitialized( people.get( 1 ).aliases ) ).isTrue();
			assertThat( people.get( 1 ).aliases ).containsExactlyInAnyOrder( "Jackie", "J" );
		} );
	}

	private SqmInterpretationsKey queryPlanKey(SharedSessionContractImplementor session) {
		return SqmInterpretationsKey.createInterpretationsKey(
				(InterpretationsKeySource) session.createSelectionQuery( QUERY, String.class )
		);
	}

	private void assertQueryPlan(
			boolean stateless,
			SessionFactoryScope scope,
			Consumer<SharedSessionContractImplementor> configureFilters,
			boolean cacheHit,
			String... expectedNames
	) {
		inTransaction( stateless, scope, session -> {
			configureFilters.accept( session );
			var query = session.createSelectionQuery( QUERY, String.class );
			// Exclude HQL interpretation hits: these assertions concern the executable plan.
			var statistics = scope.getSessionFactory().getStatistics();
			statistics.clear();
			assertThat( query.getResultList() ).containsExactly( expectedNames );
			assertThat( statistics.getQueryPlanCacheHitCount() ).isEqualTo( cacheHit ? 1 : 0 );
			assertThat( statistics.getQueryPlanCacheMissCount() ).isEqualTo( cacheHit ? 0 : 1 );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void scalarParameterUsesExecutingSession(boolean stateless, SessionFactoryScope scope) {
		var plan = scope.fromSession( session -> {
			session.enableFilter( "person.name" ).setParameter( "value", "John" );
			return createPlan( session );
		} );

		inTransaction( stateless, scope, session -> {
			var filter = session.enableFilter( "person.name" ).setParameter( "value", "Jack" );
			assertThat( plan.load( 1L, session ) ).isNull();
			assertThat( plan.load( 2L, session ).name ).isEqualTo( "Jack" );

			filter.setParameter( "value", "John" );
			assertThat( plan.load( 1L, session ).name ).isEqualTo( "John" );
			assertThat( plan.load( 2L, session ) ).isNull();

			filter.setParameter( "value", null );
			assertThat( plan.load( 1L, session ) ).isNull();
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void listParameterUsesExecutingSession(boolean stateless, SessionFactoryScope scope) {
		var plan = scope.fromSession( session -> {
			session.enableFilter( "person.names" ).setParameterList( "value", List.of( "John", "missing" ) );
			return createPlan( session );
		} );

		inTransaction( stateless, scope, session -> {
			var filter = session.enableFilter( "person.names" )
					.setParameterList( "value", List.of( "missing", "Jack" ) );
			assertThat( plan.load( 1L, session ) ).isNull();
			assertThat( plan.load( 2L, session ).name ).isEqualTo( "Jack" );

			filter.setParameterList( "value", new LinkedHashSet<>( List.of( "John", "missing" ) ) );
			assertThat( plan.load( 1L, session ).name ).isEqualTo( "John" );
			assertThat( plan.load( 2L, session ) ).isNull();
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void convertedParameterUsesExecutingSession(boolean stateless, SessionFactoryScope scope) {
		var plan = scope.fromSession( session -> {
			session.enableFilter( "person.active" ).setParameter( "value", true );
			return createPlan( session );
		} );

		inTransaction( stateless, scope, session -> {
			session.enableFilter( "person.active" ).setParameter( "value", false );
			assertThat( plan.load( 1L, session ) ).isNull();
			assertThat( plan.load( 2L, session ).name ).isEqualTo( "Jack" );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void resolverIsEvaluatedAtExecution(boolean stateless, SessionFactoryScope scope) {
		try {
			NameResolver.VALUE.set( "John" );
			var plan = scope.fromSession( session -> {
				session.enableFilter( "person.resolvedName" );
				return createPlan( session );
			} );

			NameResolver.VALUE.set( "Jack" );
			inTransaction( stateless, scope, session -> {
				session.enableFilter( "person.resolvedName" );
				assertThat( plan.load( 1L, session ) ).isNull();
				assertThat( plan.load( 2L, session ).name ).isEqualTo( "Jack" );
			} );
		}
		finally {
			NameResolver.VALUE.remove();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void disabledFilterCannotReusePreviousValue(boolean stateless, SessionFactoryScope scope) {
		var plan = scope.fromSession( session -> {
			session.enableFilter( "person.name" ).setParameter( "value", "John" );
			return createPlan( session );
		} );

		inTransaction( stateless, scope, session -> {
			assertThatThrownBy( () -> plan.load( 1L, session ) )
					.isInstanceOf( ExecutionException.class )
					.hasMessageContaining( "person.name" );
		} );
	}

	private SingleIdLoadPlan<Person> createPlan(SharedSessionContractImplementor session) {
		var factory = session.getFactory();
		var persister = factory.getMappingMetamodel().getEntityDescriptor( Person.class );
		var identifier = persister.getIdentifierMapping();
		var parameters = JdbcParametersList.newBuilder();
		var select = LoaderSelectBuilder.createSelect(
				persister,
				null,
				identifier,
				null,
				1,
				session.getLoadQueryInfluencers(),
				LockOptions.NONE,
				parameters::add,
				new SqlAliasBaseManager(),
				factory
		);
		return new SingleIdLoadPlan<>(
				persister,
				identifier,
				select,
				parameters.build(),
				LockOptions.NONE,
				factory
		);
	}

	private void inTransaction(
			boolean stateless,
			SessionFactoryScope scope,
			Consumer<SharedSessionContractImplementor> action
	) {
		if ( stateless ) {
			scope.inStatelessTransaction( action::accept );
		}
		else {
			scope.inTransaction( action::accept );
		}
	}

	@Entity(name = "FilterParameterPerson")
	@FilterDef(
			name = "person.name",
			defaultCondition = "name = :value",
			parameters = @ParamDef(name = "value", type = String.class),
			applyToLoadByKey = true
	)
	@FilterDef(
			name = "person.names",
			defaultCondition = "name in (:value)",
			parameters = @ParamDef(name = "value", type = String.class),
			applyToLoadByKey = true
	)
	@FilterDef(
			name = "person.active",
			defaultCondition = "active = :value",
			parameters = @ParamDef(name = "value", type = YesNoConverter.class),
			applyToLoadByKey = true
	)
	@FilterDef(
			name = "person.resolvedName",
			defaultCondition = "name = :value",
			parameters = @ParamDef(name = "value", type = String.class, resolver = NameResolver.class),
			applyToLoadByKey = true
	)
	@Filter(name = "person.name")
	@Filter(name = "person.names")
	@Filter(name = "person.active")
	@Filter(name = "person.resolvedName")
	@FilterDef(name = "person.activeOnly", defaultCondition = "active = 'Y'")
	@Filter(name = "person.activeOnly")
	@FilterDef(
			name = "person.namesWithExclusions",
			defaultCondition = "name in (:included) and name not in (:excluded)",
			parameters = {
					@ParamDef(name = "included", type = String.class),
					@ParamDef(name = "excluded", type = String.class)
			}
	)
	@Filter(name = "person.namesWithExclusions")
	@FilterDef(
			name = "person.resolvedNames",
			defaultCondition = "name in (:value)",
			parameters = @ParamDef(name = "value", type = String.class, resolver = NamesResolver.class)
	)
	@Filter(name = "person.resolvedNames")
	@FilterDef(
			name = "person.convertedNames",
			defaultCondition = "name = :value",
			parameters = @ParamDef(name = "value", type = NameListConverter.class)
	)
	@Filter(name = "person.convertedNames")
	static class Person {
		@Id
		Long id;
		String name;
		@Column(length = 1)
		@Convert(converter = YesNoConverter.class)
		boolean active;
		@ElementCollection
		@Fetch(FetchMode.SUBSELECT)
		List<String> aliases = new ArrayList<>();

		Person() {
		}

		Person(Long id, String name, boolean active) {
			this.id = id;
			this.name = name;
			this.active = active;
		}
	}

	public static class NameResolver implements Supplier<String> {
		static final ThreadLocal<String> VALUE = new ThreadLocal<>();

		@Override
		public String get() {
			return VALUE.get();
		}
	}

	public static class NamesResolver implements Supplier<Iterable<String>> {
		static final ThreadLocal<Iterable<String>> VALUE = new ThreadLocal<>();

		@Override
		public Iterable<String> get() {
			return VALUE.get();
		}
	}

	public static class NameListConverter implements AttributeConverter<List<String>, String> {
		@Override
		public String convertToDatabaseColumn(List<String> attribute) {
			return attribute == null ? null : String.join( ",", attribute );
		}

		@Override
		public List<String> convertToEntityAttribute(String dbData) {
			return dbData == null ? null : List.of( dbData.split( "," ) );
		}
	}
}
