package org.hibernate.orm.test.stream;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.Join;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.NaturalId;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.internal.scrollable.ListScrollableResults;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.query.sqm.sql.spi.SqmTranslator;
import org.hibernate.query.sqm.sql.spi.StandardSqmTranslatorFactory;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.testing.orm.junit.DialectFeatureCheck;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SettingProvider;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = {
		CollectionFetchScrollValidationTest.Owner.class,
		CollectionFetchScrollValidationTest.Child.class,
		CollectionFetchScrollValidationTest.ChildDetail.class,
		CollectionFetchScrollValidationTest.Holder.class,
		CollectionFetchScrollValidationTest.CompositeOwner.class,
		CollectionFetchScrollValidationTest.CompositeChild.class
})
@SessionFactory(useCollectingStatementObserver = true)
@ServiceRegistry(settingProviders = @SettingProvider(
		settingName = QuerySettings.SEMANTIC_QUERY_TRANSLATOR,
		provider = CollectionFetchScrollValidationTest.TranslatorProvider.class
))
class CollectionFetchScrollValidationTest {
	private static final String FETCH = "from Owner o join fetch o.children c";

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 2; id++ ) {
				var owner = new Owner();
				owner.id = id;
				owner.name = "same name";
				owner.secondaryName = "same secondary name";
				owner.code = "owner-" + id;
				owner.createdOn = LocalDate.of( 2020, 1, (int) id );
				owner.upperName = "same name";
				session.persist( owner );
				var holder = new Holder();
				holder.id = id;
				holder.owner = owner;
				holder.info = new HolderInfo();
				holder.info.reference = owner;
				holder.info.label = "label";
				session.persist( holder );
				var composite = new CompositeOwner();
				composite.id = new OwnerId( 1, (int) id );
				composite.name = "same composite name";
				holder.compositeOwner = composite;
				session.persist( composite );
				for ( long childId = id; childId <= 6; childId += 2 ) {
					var child = new Child();
					child.id = childId;
					child.name = "child-" + childId;
					child.owner = owner;
					var detail = new ChildDetail();
					detail.id = childId;
					session.persist( detail );
					child.detail = detail;
					session.persist( child );
					var compositeChild = new CompositeChild();
					compositeChild.id = childId;
					compositeChild.owner = composite;
					session.persist( compositeChild );
				}
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"", " order by o.name", " order by lower(o.name)", " order by abs(o.id)",
			" order by case when o.name = 'x' then 0 else 1 end",
			" order by case o.name when 'x' then 0 else 1 end",
			" order by o.formulaId", " order by o.upperName", " order by cast(o.id as String)"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void incrementalOrdering(String suffix, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			sql.clear();
			try ( var rows = session.createSelectionQuery( FETCH + suffix, Owner.class ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				var ids = new ArrayList<Long>();
				while ( rows.next() ) {
					assertChildren( rows.get() );
					ids.add( rows.get().id );
				}
				assertThat( ids ).containsExactlyInAnyOrder( 1L, 2L );
			}
			assertThat( sql.getSqlQueries() ).hasSize( 1 );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			" order by c.id", " order by c.id, o.id", " order by o.name, c.id",
			" order by o.name, o.id, c.id", " order by o.id desc, c.id desc", " order by o, c.id",
			" order by o.code, c.id", " order by fk(c.owner), c.id",
			" where o.id = 1 order by c.id", " where o.code = 'owner-1' order by c.id"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void unsupportedOrderingMaterializesList(String suffix, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery( FETCH + suffix, Owner.class );
			assertMaterialized( query, scope );
			try ( var stream = query.getResultStream() ) {
				assertThat( stream.toList() ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "order by c.id", "order by o.id, c.id", "order by 1, c.id", "order by 1 desc, c.id" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void tupleValuesArePreserved(String ordering, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select o, c.id from Owner o join o.children c join fetch o.children " + ordering,
					Object[].class
			);
			var expected = query.getResultList();
			try ( var rows = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				var actual = new ArrayList<Object[]>();
				while ( rows.next() ) {
					actual.add( rows.get() );
				}
				assertThat( actual ).usingRecursiveComparison().isEqualTo( expected );
			}
			try ( var stream = query.getResultStream() ) {
				var rows = stream.toList();
				assertThat( rows ).hasSize( 6 );
				assertThat( rows ).extracting( row -> row[1] ).containsExactlyInAnyOrder( 1L, 2L, 3L, 4L, 5L, 6L );
				rows.forEach( row -> assertChildren( (Owner) row[0] ) );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"select o, o.code from Owner o order by 2 desc, 1",
			"select o, o.code from Owner o join fetch o.children order by 2 desc, 1",
			"select o.code, o from Owner o join fetch o.children order by 1 desc, 2 desc",
			"select o from Owner o join fetch o.children order by o desc, o.id",
			"select o from Owner o join fetch o.children c order by o.id desc, c.owner, c.owner.id",
			"select o from Owner o join fetch o.children c order by 1 desc, c.owner",
			"select o from Owner o join fetch o.orderedChildren order by 1 desc",
			"select o from Owner o join fetch o.orderedChildren c order by o.id desc, c.id desc, c.id"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21425")
	void columnOrderedMoreThanOnce(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery( hql, Object.class );
			var expected = query.getResultList();
			assertThat( expected ).extracting( CollectionFetchScrollValidationTest::owner )
					.extracting( owner -> owner.id ).containsExactly( 2L, 1L );
			try ( var stream = query.getResultStream() ) {
				assertThat( stream.toList() ).usingRecursiveComparison().isEqualTo( expected );
			}
		} );
	}

	private static Owner owner(Object result) {
		return result instanceof Object[] row
				? (Owner) Arrays.stream( row ).filter( Owner.class::isInstance ).findFirst().orElseThrow()
				: (Owner) result;
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@RequiresDialectFeature(feature = SupportsRand.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void randomOrderingRequiresIdentifierFirst(boolean identifierFirst, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var ordering = identifierFirst ? " order by o.id, rand()" : " order by rand()";
			try ( var rows = session.createSelectionQuery( FETCH + ordering, Owner.class ).scroll() ) {
				assertThat( rows instanceof ListScrollableResults<?> ).isEqualTo( !identifierFirst );
				var ids = new ArrayList<Long>();
				while ( rows.next() ) {
					assertChildren( rows.get() );
					ids.add( rows.get().id );
				}
				assertThat( ids ).containsExactlyInAnyOrder( 1L, 2L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "size(o.children)", "(select max(c2.id) from Child c2 where c2.owner = o)" })
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(MySQLDialect.class)
	@RequiresDialect(MariaDBDialect.class)
	@RequiresDialect(SQLServerDialect.class)
	@RequiresDialect(SpannerDialect.class)
	@RequiresDialect(SpannerPostgreSQLDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void subqueryOrdering(String expression, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertIncremental( session.createSelectionQuery( FETCH + " order by " + expression, Owner.class ) );
			try ( var rows = session.createSelectionQuery(
					FETCH + " order by o.id, " + expression,
					Owner.class
			).scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				while ( rows.next() ) {
					assertChildren( rows.get() );
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void ownerScalarsAndConstructors(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertIncremental( session.createSelectionQuery( "select o, o.name " + FETCH, Object[].class ) );
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( OwnerResult.class );
			var owner = criteria.from( Owner.class );
			owner.fetch( "children" );
			criteria.select( builder.construct( OwnerResult.class, owner ) );
			assertIncremental( session.createQuery( criteria ) );
			try ( var stream = session.createQuery( criteria ).getResultStream() ) {
				assertThat( stream.toList() ).allSatisfy( result -> assertChildren( result.owner ) );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void multipleSelectedEntities(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select h, o from Holder h, Owner o join fetch o.children order by h.id, o.id",
					Object[].class
			);
			assertIncremental( query );
			try ( var stream = query.getResultStream() ) {
				var tuples = stream.toList();
				assertThat( tuples ).extracting( row -> ((Holder) row[0]).id ).containsExactly( 1L, 1L, 2L, 2L );
				assertThat( tuples ).extracting( row -> ((Owner) row[1]).id ).containsExactly( 1L, 2L, 1L, 2L );
				tuples.forEach( tuple -> assertChildren( (Owner) tuple[1] ) );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(ints = { 3, 6 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void orderByExpressionOfJoinedRows(int limit, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select o, j.id from Owner o join o.children j join fetch o.children order by abs(j.id - 4), j.id",
					Object[].class
			);
			if ( limit < 6 ) {
				query.setMaxResults( limit );
			}
			assertIncremental( query );
			try ( var stream = query.getResultStream() ) {
				var tuples = stream.toList();
				assertThat( tuples ).extracting( row -> (Long) row[1] )
						.containsExactlyElementsOf( List.of( 4L, 3L, 5L, 2L, 6L, 1L ).subList( 0, limit ) );
				tuples.forEach( tuple -> assertChildren( (Owner) tuple[0] ) );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void tupleTransformerIsCalledOncePerResult(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var second = session.getReference( Owner.class, 2L );
			var calls = new AtomicInteger();
			var query = session.createQuery( "select o.name, o " + FETCH + " order by o.id", Object[].class )
					.setTupleTransformer( (tuple, aliases) -> {
						calls.incrementAndGet();
						return new OwnerResult( (Owner) tuple[1] );
					} );
			try ( var stream = query.getResultStream() ) {
				var iterator = stream.iterator();
				assertThat( calls.get() ).isZero();
				assertChildren( iterator.next().owner );
				assertThat( calls.get() ).isOne();
				assertThat( Hibernate.isInitialized( second ) ).isFalse();
				iterator.next();
				assertThat( iterator.hasNext() ).isFalse();
				assertThat( calls.get() ).isEqualTo( 2 );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void distinctResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var from = " from Owner o join o.children j join fetch o.children order by o.id";
			var query = session.createSelectionQuery( "select distinct o" + from, Owner.class );
			assertIncremental( query );
			try ( var stream = query.getResultStream() ) {
				assertThat( stream.toList() ).hasSize( 2 ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren );
			}
			assertMaterialized( session.createSelectionQuery( "select distinct o, o.name" + from, Object[].class ), scope );
		} );
	}

	@Test
	@RequiresDialect(MariaDBDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void distinctOrderedBySelectedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select distinct o from Owner o join o.children j join fetch o.children order by lower(o.code) desc",
					Owner.class
			);
			assertIncremental( query );
			try ( var stream = query.getResultStream() ) {
				assertThat( stream.toList() ).extracting( owner -> owner.id ).containsExactly( 2L, 1L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"from Owner o join o.children j join fetch o.children order by lower(j.name)",
			"from Child j join j.owner o join fetch o.children order by lower(j.name)"
	})
	// MariaDB permits ordering by a value outside the distinct select list.
	@RequiresDialect(MariaDBDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void distinctOrderedByAnotherEntity(String from, SessionFactoryScope scope) {
		assertDistinctOwners( "select distinct o " + from, scope );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"from Child j join j.owner o join fetch o.children",
			"from Owner o join Child j on j.owner = o join fetch o.children",
			"from Child j, Owner o join fetch o.children where j.owner = o"
	})
	// MariaDB and Sybase permit ordering by a value outside the distinct select list.
	@RequiresDialect(MariaDBDialect.class)
	@RequiresDialect(SybaseASEDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void distinctOrderedByAliasOfAnotherEntity(String from, SessionFactoryScope scope) {
		var child = scope.fromTransaction( session -> session.find( Child.class, 4L ) );
		assertDistinctOwners(
				"select distinct o " + from + " order by case when j = :child then 0 else 1 end, o.id",
				query -> query.setParameter( "child", child ),
				scope
		);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			", generate_series(1, 2) j",
			" join generate_series(1, 2) j on 1 = 1"
	})
	@RequiresDialect(MariaDBDialect.class)
	@RequiresDialect(SybaseASEDialect.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsGenerateSeries.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void distinctOrderedByFunctionAlias(String from, SessionFactoryScope scope) {
		assertDistinctOwners(
				"select distinct o from Owner o join fetch o.children" + from
						+ " order by case when j = 1 then 0 else 1 end, o.id",
				scope
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void distinctOrderedByRowNumber(SessionFactoryScope scope) {
		assertDistinctOwners(
				"select distinct o from Owner o join o.children j join fetch o.children order by row_number() over(order by j.id)",
				scope
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void distinctOrderedByFetchedElement(SessionFactoryScope scope) {
		assertDistinctOwners( "select distinct o " + FETCH + " order by o.id, c.id", scope );
	}

	private static void assertDistinctOwners(String hql, SessionFactoryScope scope) {
		assertDistinctOwners( hql, query -> {}, scope );
	}

	private static void assertDistinctOwners(
			String hql,
			Consumer<SelectionQuery<Owner>> parameters,
			SessionFactoryScope scope) {
		for ( boolean paginated : new boolean[] { false, true } ) {
			scope.inTransaction( session -> {
				var query = session.createSelectionQuery( hql, Owner.class );
				parameters.accept( query );
				if ( paginated ) {
					query.setMaxResults( 3 );
				}
				try ( var stream = query.getResultStream() ) {
					var owners = stream.toList();
					assertThat( owners ).extracting( owner -> owner.id ).containsExactlyInAnyOrder( 1L, 2L );
					owners.forEach( CollectionFetchScrollValidationTest::assertChildren );
					assertThat( owners ).containsExactlyElementsOf( query.getResultList() );
				}
				try ( var rows = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
					assertThat( rows ).isInstanceOf( ListScrollableResults.class );
				}
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void collectionOrderWithOrdinaryJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select o from Owner o join o.children j join fetch o.children c order by o.id, c.id",
					Owner.class
			);
			assertMaterialized( query, scope );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void unionOfTuples(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var branch = "select o, o.code " + FETCH;
			var hql = "(" + branch + " union all " + branch + ") order by 2";
			assertMaterialized( session.createSelectionQuery( hql, Object[].class ), scope );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void unionOfJoinedEntities(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var branch = "select o from Holder h join h.owner o join fetch o.children";
			var hql = "(" + branch + " union " + branch + ") order by 1";
			var query = session.createSelectionQuery( hql, Owner.class );
			assertIncremental( query );
			try ( var stream = query.getResultStream() ) {
				assertThat( stream.toList() ).hasSize( 2 ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren );
			}
			assertThat( query.getResultList() ).hasSize( 2 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void unionOfUnionAll(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var hql = "(" + FETCH + " where o.id = 1 union all " + FETCH + " where o.id = 1 union " + FETCH + ")";
			var query = session.createSelectionQuery( hql, Owner.class );
			assertIncremental( query );
			try ( var stream = query.getResultStream() ) {
				var owners = stream.toList();
				assertThat( owners ).extracting( owner -> owner.id ).containsExactlyInAnyOrder( 1L, 2L );
				owners.forEach( CollectionFetchScrollValidationTest::assertChildren );
			}
			assertThat( query.getResultList() ).hasSize( 2 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void overlappingUnionAll(SessionFactoryScope scope) {
		for ( int limit : new int[] { 3, 4 } ) {
			scope.inTransaction( session -> {
				var second = session.getReference( Owner.class, 2L );
				var query = session.createSelectionQuery( "(" + FETCH + " union all " + FETCH + ") order by 1", Owner.class );
				if ( limit < 4 ) {
					query.setMaxResults( limit );
				}
				try ( var stream = query.getResultStream() ) {
					var iterator = stream.iterator();
					for ( int i = 0; i < 2; i++ ) {
						var owner = iterator.next();
						assertThat( owner.id ).isEqualTo( 1L );
						assertChildren( owner );
						assertThat( Hibernate.isInitialized( second ) ).isFalse();
					}
					for ( int i = 2; i < limit; i++ ) {
						var owner = Hibernate.unproxy( iterator.next(), Owner.class );
						assertThat( owner.id ).isEqualTo( 2L );
						assertChildren( owner );
					}
					assertThat( iterator.hasNext() ).isFalse();
				}
			} );
		}
	}

	public record OwnerResult(Owner owner) {
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void transformedResultsUseListSemantics(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery( FETCH + " order by o.id", Owner.class )
					.setResultListTransformer( rows -> List.of( rows.get( rows.size() - 1 ) ) );
			try ( var stream = query.getResultStream() ) {
				assertThat( stream.toList() ).extracting( owner -> owner.id ).containsExactly( 2L );
			}
			assertIncremental( session.createQuery( "select o " + FETCH, Tuple.class ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, Integer.MAX_VALUE })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	@SkipForDialect(dialectClass = InformixDialect.class, reason = "Informix doesn't support window functions directly in the order by clause, but requires them to be in the select clause")
	void windowOrderingByFetchedElementMaterializes(int limit, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( var ordering : List.of( "row_number() over(order by c.id)", "o.id, row_number() over(order by c.id)" ) ) {
				assertMaterialized(
						session.createSelectionQuery( FETCH + " order by " + ordering, Owner.class ).setMaxResults( limit ),
						scope
				);
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void deliveryIsIncrementalOnlyForSupportedQueries(SessionFactoryScope scope) {
		for ( boolean supported : new boolean[] { true, false } ) {
			scope.inTransaction( session -> {
				var second = session.getReference( Owner.class, 2L );
				var sql = scope.getCollectingStatementObserver();
				sql.clear();
				try ( var stream = session.createSelectionQuery(
						FETCH + (supported ? " order by o.id" : " order by c.id"),
						Owner.class
				).getResultStream() ) {
					assertThat( Hibernate.isInitialized( second ) ).isEqualTo( !supported );
					var first = stream.iterator().next();
					assertThat( first.id ).isEqualTo( 1L );
					assertChildren( first );
					assertThat( Hibernate.isInitialized( second ) ).isEqualTo( !supported );
				}
				assertThat( sql.getSqlQueries() ).hasSize( 1 );
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void criteriaAndEntityGraphs(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Owner.class );
			var owner = criteria.from( Owner.class );
			var children = (Join<?, ?>) owner.fetch( "children" );
			criteria.select( owner ).orderBy( builder.asc( children.get( "id" ) ) );
			assertMaterialized( session.createQuery( criteria ), scope );
			criteria.orderBy( builder.asc( owner.get( "id" ) ), builder.asc( children.get( "id" ) ) );
			assertMaterialized( session.createQuery( criteria ), scope );
			criteria.orderBy( builder.asc( owner.get( "id" ) ) );
			try ( var rows = session.createQuery( criteria ).scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				while ( rows.next() ) {
					assertChildren( rows.get() );
				}
			}
			criteria.orderBy( builder.asc(
					builder.<Integer>selectCase().when( builder.greaterThan( owner.get( "id" ), 0L ), 1 ).otherwise( 0 )
			) );
			try ( var rows = session.createQuery( criteria ).scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				assertThat( rows.next() ).isTrue();
				assertChildren( rows.get() );
			}
			var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNodes( "children" );
			// the graph fetches the collection by a join of its own, outside the derived
			// table which numbers the rows of the join of the query, and so each owner
			// is a result for each of its children, and its rows are read together
			try ( var rows = session.createSelectionQuery( "from Owner o join o.children c order by c.id", Owner.class )
					.setEntityGraph( graph, GraphSemantic.FETCH )
					.scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				var ids = new ArrayList<Long>();
				while ( rows.next() ) {
					ids.add( rows.get().id );
					assertChildren( rows.get() );
				}
				assertThat( ids ).containsExactly( 1L, 2L, 1L, 2L, 1L, 2L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "h.owner.name", "o.name", "lower(o.name)", "h.info.label", "h.info.reference.name" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void ordinaryToOneOrdering(String ordering, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			try ( var rows = session.createSelectionQuery(
					"from Holder h join fetch h.owner o join fetch o.children c order by " + ordering,
					Holder.class
			).scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				while ( rows.next() ) {
					assertChildren( rows.get().owner );
				}
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "h.id = 1", "restricted.id > 0" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void additionalJoinConditions(String condition, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var hql = "from Holder h join fetch h.owner o join fetch o.children c "
					+ "left join h.owner restricted on " + condition;
			assertIncremental( session.createSelectionQuery( hql + " order by restricted.name, h.id", Holder.class ) );
			try ( var rows = session.createSelectionQuery( hql + " order by h.id, restricted.name", Holder.class ).scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				while ( rows.next() ) {
					assertChildren( rows.get().owner );
				}
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "first", "last" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsBackwardsScrollableResultSets.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void selectedJoinAndNullOwners(String nullOrder, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 3; id <= 4; id++ ) {
				var holder = new Holder();
				holder.id = id;
				session.persist( holder );
			}
		} );
		scope.inTransaction( session -> {
			// each holder without an owner is a row of the query
			var expected = nullOrder.equals( "first" )
					? Arrays.asList( null, null, 1L, 2L )
					: Arrays.asList( 1L, 2L, null, null );
			try ( var rows = session.createSelectionQuery(
					"select o from Holder h left join h.owner o left join fetch o.children c order by o.id nulls " + nullOrder,
					Owner.class
			).scroll( ScrollMode.SCROLL_INSENSITIVE ) ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				for ( var id : expected ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.get() == null ? null : rows.get().id ).isEqualTo( id );
				}
				assertThat( rows.next() ).isFalse();
				for ( int i = expected.size() - 1; i >= 0; i-- ) {
					assertThat( rows.previous() ).isTrue();
					assertThat( rows.get() == null ? null : rows.get().id ).isEqualTo( expected.get( i ) );
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void rightJoinOrdering(SessionFactoryScope scope) {
		outerJoinOrdering( "right", scope );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void fullJoinOrdering(SessionFactoryScope scope) {
		outerJoinOrdering( "full", scope );
	}

	private void outerJoinOrdering(String joinType, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var orphan = new Owner();
			orphan.id = 3L;
			orphan.name = "orphan";
			orphan.code = "owner-3";
			session.persist( orphan );
		} );
		scope.inTransaction( session -> {
			var hql = "select h from Holder h " + joinType + " join h.owner o left join fetch h.owner p left join fetch p.children c";
			assertIncremental( session.createSelectionQuery( hql + " order by o.name, h.id", Holder.class ) );
			try ( var rows = session.createSelectionQuery( hql + " order by h.id nulls first, o.name", Holder.class ).scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				var ids = new ArrayList<Long>();
				while ( rows.next() ) {
					var holder = rows.get();
					ids.add( holder == null ? null : holder.id );
					if ( holder != null ) {
						assertChildren( holder.owner );
					}
				}
				assertThat( ids ).containsExactly( null, 1L, 2L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "union", "union all" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void unions(String operator, SessionFactoryScope scope) {
		assertSetOperationIncremental( operator, scope );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsIntersect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void intersect(SessionFactoryScope scope) {
		assertSetOperationIncremental( "intersect", scope );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsExcept.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void except(SessionFactoryScope scope) {
		assertSetOperationIncremental( "except", scope );
	}

	private void assertSetOperationIncremental(String operator, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var hql = "(" + FETCH + " " + operator + " " + FETCH + ") order by 1";
			var query = session.createSelectionQuery( hql, Owner.class );
			assertIncremental( query );
			assertStreamMatchesList( query );
			assertIncremental( query.setMaxResults( 3 ) );
			assertStreamMatchesList( query );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void criteriaSetOperations(boolean leftNested, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var branch = builder.createQuery( Owner.class );
			var owner = branch.from( Owner.class );
			owner.fetch( "children" );
			branch.select( owner );
			var union = builder.unionAll( branch, branch );
			var query = session.createQuery(
					leftNested ? builder.unionAll( union, branch ) : builder.unionAll( branch, union )
			);
			assertIncremental( query );
			try ( var stream = query.getResultStream() ) {
				assertThat( stream.toList() ).hasSize( 6 ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void compositeIdentifier(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var hql = "from CompositeOwner o join fetch o.children c";
			assertMaterialized( session.createSelectionQuery( hql + " order by o.id.first, c.id", CompositeOwner.class ), scope );
			assertMaterialized( session.createSelectionQuery(
					hql + " where o.id.first = 1 order by o.id.second, c.id",
					CompositeOwner.class
			), scope );
			assertMaterialized(
					session.createSelectionQuery( hql + " order by o.id.second, o.id.first, c.id", CompositeOwner.class ),
					scope
			);
			for ( var ordering : List.of( "o.id.first", "o.id" ) ) {
				try ( var rows = session.createSelectionQuery( hql + " order by " + ordering, CompositeOwner.class ).scroll() ) {
					assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
					while ( rows.next() ) {
						assertThat( rows.get().children ).hasSize( 3 );
					}
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void parametersDoNotEstablishGrouping(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery( FETCH + " where o.id = :id or o.id = :id order by c.id", Owner.class );
			for ( long id : new long[] { 1, 2, 1 } ) {
				assertMaterialized( query.setParameter( "id", id ), scope );
			}
			var list = session.createSelectionQuery( FETCH + " where o.id in (:ids) order by c.id", Owner.class );
			for ( var ids : List.of( List.of( 1L ), List.of( 1L, 2L ), List.of( 2L ) ) ) {
				assertMaterialized( list.setParameterList( "ids", ids ), scope );
			}
		} );
	}

	@ParameterizedTest
	@CsvSource({ "true, c.id", "false, c.id", "true, 'o.id, c.id'", "false, 'o.id, c.id'" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void paginationAndPlanReuse(boolean listFirst, String ordering, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery( FETCH + " order by " + ordering, Owner.class );
			if ( listFirst ) {
				query.getResultList();
			}
			var sql = scope.getCollectingStatementObserver();
			for ( int first : new int[] { 0, 1, 0 } ) {
				query.setFirstResult( first ).setMaxResults( 1 );
				sql.clear();
				var expected = query.getResultList();
				assertThat( expected ).extracting( owner -> owner.id ).containsExactly( first + 1L );
				var listSql = List.copyOf( sql.getSqlQueries() );
				try ( var rows = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
					assertThat( rows ).isInstanceOf( ListScrollableResults.class );
				}
				sql.clear();
				try ( var stream = query.getResultStream() ) {
					assertThat( stream.toList() ).containsExactlyElementsOf( expected );
				}
				assertThat( sql.getSqlQueries() ).hasSize( 1 ).containsExactlyElementsOf( listSql );
				sql.clear();
				assertThat( query.getResultList() ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren )
						.containsExactlyElementsOf( expected );
				assertThat( sql.getSqlQueries() ).containsExactlyElementsOf( listSql );
			}
			assertStreamMatchesList( query.setFirstResult( 0 ).setMaxResults( 0 ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(classes = { Object[].class, Tuple.class })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void wrappedEntityPaginationMatchesList(Class<?> resultType, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery( "select o " + FETCH + " order by o.id", resultType );
			for ( int first = 0; first < 3; first++ ) {
				assertIncremental( query.setFirstResult( first ).setMaxResults( 1 ) );
				assertStreamMatchesList( query );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(classes = { Object[].class, Tuple.class })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void graphPaginationMatchesList(Class<?> resultType, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNodes( "children" );
			var query = session.createQuery( "select o from Owner o order by o.id", resultType )
					.setHint( GraphSemantic.FETCH.getJakartaHintName(), graph ).setFirstResult( 1 ).setMaxResults( 1 );
			assertIncremental( query );
			assertStreamMatchesList( query );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void transformedEntityPaginationMatchesList(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery( "select o " + FETCH + " order by o.id", Owner.class )
					.setTupleTransformer( (tuple, aliases) -> new OwnerResult( (Owner) tuple[0] ) );
			for ( int first = 0; first < 3; first++ ) {
				assertIncremental( query.setFirstResult( first ).setMaxResults( 1 ) );
				assertStreamMatchesList( query );
			}
		} );
	}

	private static void assertStreamMatchesList(SelectionQuery<?> query) {
		var expected = query.getResultList();
		try ( var stream = query.getResultStream() ) {
			assertThat( stream.toList() ).usingRecursiveComparison().isEqualTo( expected );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void fallbackInterpretationsAreReused(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var factory = (CountingTranslatorFactory) session.getFactory().getQueryEngine().getSqmTranslatorFactory();
			var query = session.createSelectionQuery( FETCH + " where o.id > :lowerBound order by c.id", Owner.class );
			for ( int i = 0; i < 4; i++ ) {
				query.setParameter( "lowerBound", i % 2 );
				var before = factory.translations.get();
				try ( var stream = query.getResultStream() ) {
					assertThat( stream.toList() ).hasSize( 2 - i % 2 );
				}
				assertThat( query.getResultList() ).hasSize( 2 - i % 2 );
				assertThat( factory.translations.get() - before ).isEqualTo( i == 0 ? 2 : 0 );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void scalarScrollDoesNotApplyListTransformer(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery( "select c.id from Child c order by c.id", Long.class )
					.setResultListTransformer( rows -> List.of( rows.get( rows.size() - 1 ) ) );
			assertThat( query.getResultList() ).containsExactly( 6L );
			try ( var rows = query.scroll() ) {
				assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
				var ids = new ArrayList<Long>();
				while ( rows.next() ) {
					ids.add( rows.get() );
				}
				assertThat( ids ).containsExactly( 1L, 2L, 3L, 4L, 5L, 6L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"from Holder h join fetch h.compositeOwner o join fetch o.children order by o.name",
			"from Owner o join fetch o.children order by o.secondaryName",
			"from Owner o join fetch o.children order by lower(o.secondaryName)"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void limitedAttributeOrderingRemainsIncremental(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int max : new int[] { Integer.MAX_VALUE, 1 } ) {
				try ( var rows = session.createQuery( hql, Object.class ).setMaxResults( max ).scroll() ) {
					assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
					int count = 0;
					while ( rows.next() ) {
						var result = rows.get();
						if ( result instanceof Owner owner ) {
							assertChildren( owner );
						}
						else {
							var children = ((Holder) result).compositeOwner.children;
							assertThat( Hibernate.isInitialized( children ) ).isTrue();
							assertThat( children ).hasSize( 3 );
						}
						count++;
					}
					assertThat( count ).isEqualTo( Math.min( max, 2 ) );
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void mappingOrderAndListPlan(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			var query = session.createSelectionQuery( "from Owner o join fetch o.orderedChildren order by o.name", Owner.class );
			for ( int max : new int[] { Integer.MAX_VALUE, 1, Integer.MAX_VALUE } ) {
				try ( var rows = query.setMaxResults( max ).scroll() ) {
					assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
					while ( rows.next() ) {
						var owner = rows.get();
						assertThat( owner.orderedChildren ).extracting( child -> child.id )
								.containsExactly( owner.id, owner.id + 2, owner.id + 4 );
					}
				}
			}
			sql.clear();
			var unordered = session.createSelectionQuery( FETCH, Owner.class );
			try ( var stream = unordered.getResultStream() ) {
				assertThat( stream.toList() ).hasSize( 2 );
			}
			sql.clear();
			unordered.getResultList();
			assertThat( sql.getSqlQueries().get( 0 ).toLowerCase() ).doesNotContain( "order by" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void materializedScrollingNavigation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var rows = session.createSelectionQuery( FETCH + " order by c.id", Owner.class ).scroll( ScrollMode.SCROLL_INSENSITIVE );
			assertThat( rows ).isInstanceOf( ListScrollableResults.class );
			assertThat( rows.getPosition() ).isZero();
			assertThat( rows.get() ).isNull();
			assertThat( rows.last() ).isTrue();
			assertThat( rows.get().id ).isEqualTo( 2L );
			assertThat( rows.isLast() ).isTrue();
			assertThat( rows.previous() ).isTrue();
			assertThat( rows.isFirst() ).isTrue();
			assertThat( rows.get().id ).isEqualTo( 1L );
			assertThat( rows.previous() ).isFalse();
			assertThat( rows.next() ).isTrue();
			assertThat( rows.position( -1 ) ).isTrue();
			assertThat( rows.next() ).isFalse();
			assertThat( rows.get() ).isNull();
			assertThat( rows.previous() ).isTrue();
			assertThat( rows.scroll( -1 ) ).isTrue();
			assertThat( rows.get().id ).isEqualTo( 1L );
			rows.afterLast();
			assertThat( rows.getPosition() ).isZero();
			assertThat( rows.position( 1 ) ).isTrue();
			rows.beforeFirst();
			assertThat( rows.first() ).isTrue();
			rows.close();
			assertThat( rows.isClosed() ).isTrue();
			assertThrows( IllegalStateException.class, rows::next );
			rows.close();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void statelessFallback(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			try ( var stream = session.createSelectionQuery( FETCH + " order by c.id", Owner.class ).getResultStream() ) {
				assertThat( stream.toList() ).hasSize( 2 ).allSatisfy( CollectionFetchScrollValidationTest::assertChildren );
			}
		} );
	}

	private static void assertIncremental(SelectionQuery<?> query) {
		try ( var rows = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
			assertThat( rows ).isNotInstanceOf( ListScrollableResults.class );
		}
	}

	private static <T> void assertMaterialized(SelectionQuery<T> query, SessionFactoryScope scope) {
		var expected = query.getResultList();
		var sql = scope.getCollectingStatementObserver();
		sql.clear();
		try ( var rows = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
			assertThat( rows ).isInstanceOf( ListScrollableResults.class );
			var actual = new ArrayList<T>();
			while ( rows.next() ) {
				actual.add( rows.get() );
			}
			assertThat( actual ).usingRecursiveComparison().isEqualTo( expected );
		}
		assertThat( sql.getSqlQueries() ).hasSize( 1 );
	}

	private static void assertChildren(Owner owner) {
		assertThat( Hibernate.isInitialized( owner.children ) ).isTrue();
		assertThat( owner.children ).extracting( child -> child.id )
				.containsExactlyInAnyOrder( owner.id, owner.id + 2, owner.id + 4 );
	}

	public static class TranslatorProvider implements SettingProvider.Provider<String> {
		@Override
		public String getSetting() {
			return CountingTranslatorFactory.class.getName();
		}
	}

	public static class CountingTranslatorFactory extends StandardSqmTranslatorFactory {
		private final AtomicInteger translations = new AtomicInteger();

		@Override
		public SqmTranslator<SelectStatement> createSelectTranslator(SqmTranslationRequest.Select request) {
			translations.incrementAndGet();
			return super.createSelectTranslator( request );
		}
	}

	public static class SupportsRand implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return DialectFeatureChecks.definesFunction( dialect, "rand" );
		}
	}

	public static class SupportsIntersect implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport().supports( SetOperator.INTERSECT );
		}
	}

	public static class SupportsExcept implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport().supports( SetOperator.EXCEPT );
		}
	}

	@Entity(name = "Owner")
	@SecondaryTable(name = "owner_details")
	static class Owner {
		@Id Long id;
		String name;
		@Column(table = "owner_details") String secondaryName;
		LocalDate createdOn;
		@Formula("id + 0") Long formulaId;
		@Column(name = "transformed_name")
		@ColumnTransformer(read = "upper(transformed_name)") String upperName;
		@NaturalId @Column(nullable = false) String code;
		@OneToMany(mappedBy = "owner") Set<Child> children = new HashSet<>();
		@OneToMany(mappedBy = "owner") @OrderBy("id") List<Child> orderedChildren;
	}

	@Entity(name = "Child")
	static class Child {
		@Id @Column(name = "child_id") Long id;
		@Column(name = "child_name") String name;
		@ManyToOne Owner owner;
		@ManyToOne(fetch = LAZY) ChildDetail detail;
	}

	@Entity(name = "ChildDetail")
	static class ChildDetail {
		@Id Long id;
	}

	@Entity(name = "Holder")
	static class Holder {
		@Id Long id;
		@ManyToOne Owner owner;
		@Embedded HolderInfo info;
		@ManyToOne(fetch = LAZY) CompositeOwner compositeOwner;
	}

	@Embeddable
	static class HolderInfo {
		String label;
		@ManyToOne(fetch = LAZY) Owner reference;
	}

	@Embeddable
	record OwnerId(@Column(name = "tenant_id") int first, @Column(name = "local_id") int second) implements Serializable {
	}

	@Entity(name = "CompositeOwner")
	static class CompositeOwner {
		@EmbeddedId OwnerId id;
		String name;
		@OneToMany(mappedBy = "owner") List<CompositeChild> children = new ArrayList<>();
	}

	@Entity(name = "CompositeChild")
	static class CompositeChild {
		@Id Long id;
		@ManyToOne CompositeOwner owner;
	}
}
