package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.Session;
import org.hibernate.annotations.Bag;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.internal.scrollable.ListScrollableResults;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// A repeated owner must not multiply bag elements, including on dialects
/// without row numbering. Genuine duplicate elements must be retained.
@DomainModel(annotatedClasses = {
		CollectionFetchBagSemanticsTest.Parent.class,
		CollectionFetchBagSemanticsTest.Child.class,
		CollectionFetchBagSemanticsTest.Detail.class
})
@SessionFactory(useCollectingStatementInspector = true)
class CollectionFetchBagSemanticsTest {
	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// Two parents: parent 1 has children 11 and 12; parent 2 has none.
			// Both parents have two occurrences of the same bag element.
			for ( int id = 1; id <= 2; id++ ) {
				var parent = new Parent();
				parent.id = id;
				parent.tags.addAll( List.of( "same", "same" ) );
				session.persist( parent );
				if ( id == 1 ) {
					for ( int childId = 11; childId <= 12; childId++ ) {
						var detail = new Detail();
						detail.id = childId;
						session.persist( detail );
						var child = new Child();
						child.id = childId;
						child.parent = parent;
						child.detail = detail;
						parent.children.add( child );
						session.persist( child );
					}
				}
			}
		} );
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	static Stream<Arguments> pages() {
		return Stream.of( FetchSource.values() ).flatMap( source ->
				Stream.of( Retrieval.values() ).flatMap( retrieval ->
						Stream.of(
								Arguments.of( source, retrieval, 0, 0 ),
								Arguments.of( source, retrieval, 0, 100 ),
								Arguments.of( source, retrieval, 0, 1 ),
								Arguments.of( source, retrieval, 1, 1 )
						)
				)
		);
	}

	@ParameterizedTest
	@MethodSource("pages")
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void completeNestedFetch(
			FetchSource source,
			Retrieval retrieval,
			int first,
			int max,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			var query = children( session, source, "", true );
			if ( max > 0 ) {
				query.setFirstResult( first ).setMaxResults( max );
			}
			var rows = read( query, retrieval, true );
			assertThat( rows ).hasSize( max == 1 ? 1 : 2 );
			assertThat( ( (Child) rows.get( 0 )[1] ).id ).isEqualTo( 11 + first );
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void restrictedOrdinaryJoin(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var rows = children( session, source, " where c.id = :child", true )
					.setParameter( "child", 11 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertChildren( (Parent) rows.get( 0 )[0], true );
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void genuineBagDuplicates(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select p, c from BagParent p join p.children c"
							+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.tags" )
							+ " order by c.id",
					Object[].class
			);
			if ( source != FetchSource.QUERY ) {
				var graph = session.createEntityGraph( Parent.class );
				graph.addAttributeNodes( "tags" );
				query.setHint( GraphSemantic.FETCH.getJakartaHintName(), graph );
			}
			var rows = query.getResultList();
			assertThat( rows ).hasSize( 2 );
			var parent = (Parent) rows.get( 0 )[0];
			assertThat( Hibernate.isInitialized( parent.tags ) ).isTrue();
			assertThat( parent.tags ).containsExactly( "same", "same" );
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void emptyCollection(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select p, d.id from BagParent p cross join BagDetail d"
							+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.children" )
							+ " where d.id = 11 order by p.id",
					Object[].class
			);
			applyGraph( session, query, source, false );
			var rows = query.getResultList();
			assertThat( rows ).hasSize( 2 );
			assertChildren( (Parent) rows.get( 0 )[0], false );
			var empty = (Parent) rows.get( 1 )[0];
			assertThat( Hibernate.isInitialized( empty.children ) ).isTrue();
			assertThat( empty.children ).isEmpty();
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchSource.class, names = { "QUERY", "BOTH" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void innerFetchFiltersEmptyOwner(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select p, d.id from BagParent p cross join BagDetail d"
							+ " join fetch p.children where d.id = 11 order by p.id",
					Object[].class
			);
			applyGraph( session, query, source, false );
			var rows = query.getResultList();
			assertThat( rows ).hasSize( 1 );
			assertChildren( (Parent) rows.get( 0 )[0], false );
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void collectionFilter(FetchSource source, SessionFactoryScope scope) {
		for ( int minimum : new int[] { 11, 12 } ) {
			scope.inTransaction( session -> {
				session.enableFilter( "minimumChild" ).setParameter( "minimum", minimum );
				var rows = children( session, source, "", true ).getResultList();
				assertThat( rows ).hasSize( 13 - minimum );
				var parent = (Parent) rows.get( 0 )[0];
				assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
				assertThat( parent.children ).extracting( child -> child.id )
						.containsExactlyElementsOf( minimum == 11 ? List.of( 12, 11 ) : List.of( 12 ) );
				assertThat( parent.children ).allSatisfy( child ->
						assertThat( Hibernate.isInitialized( child.detail ) ).isTrue()
				);
			} );
		}
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void constructorProjection(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select new " + Row.class.getName() + "(p, c) from BagParent p join p.children c"
							+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.children" )
							+ " order by c.id",
					Row.class
			);
			applyGraph( session, query, source, false );
			var rows = query.getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( rows ).extracting( row -> row.child.id ).containsExactly( 11, 12 );
			rows.forEach( row -> assertChildren( row.parent, false ) );
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@RequiresDialect(SybaseASEDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void oneSecondaryStatementPerBag(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			var rows = children( session, source, "", true ).getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( inspector.getSqlQueries() ).hasSize( 2 );
			// One ordinary join in the source, then one load of the complete bag.
			// Applying a graph to the explicit fetch must not create another join.
			assertThat( inspector.getSqlQueries() ).allSatisfy( sql ->
					assertThat( sql.split( "bag_fetch_child", -1 ) ).hasSize( 2 )
			);
			assertChildren( (Parent) rows.get( 0 )[0], true );
		} );
	}

	public record Row(Parent parent, Child child) {
	}


	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void alreadyInitializedCollection(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1 );
			Hibernate.initialize( parent.children );
			assertThat( parent.children ).allSatisfy( child ->
					assertThat( Hibernate.isInitialized( child.detail ) ).isFalse()
			);
			var rows = children( session, source, "", true ).getResultList();
			assertThat( rows ).hasSize( 2 );
			assertChildren( parent, true );
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void repeatedEntitySelection(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select p, p from BagParent p join p.children c"
							+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.children" )
							+ " order by c.id",
					Object[].class
			);
			applyGraph( session, query, source, false );
			var rows = query.getResultList();
			assertThat( rows ).hasSize( 2 );
			rows.forEach( row -> {
				assertThat( row[0] ).isSameAs( row[1] );
				assertChildren( (Parent) row[0], false );
			} );
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "Sybase materializes before the bulk collection fetch")
	void joinedEntityStreams(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select p from BagChild c join c.parent p"
							+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.children" )
							+ " order by p.id",
					Parent.class
			);
			applyGraph( session, query, source, false );
			try ( var scroll = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
				assertThat( scroll ).isNotInstanceOf( ListScrollableResults.class );
				assertThat( scroll.next() ).isTrue();
				assertChildren( scroll.get(), false );
				assertThat( scroll.next() ).isFalse();
			}
		} );
	}

	@ParameterizedTest
	@MethodSource("pages")
	@RequiresDialect(SybaseASEDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void sybaseBulkFetch(
			FetchSource source,
			Retrieval retrieval,
			int first,
			int max,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			var query = session.createSelectionQuery(
					"select p, t from BagParent p join p.tags t"
							+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.children" )
							+ " order by p.id",
					Object[].class
			);
			applyGraph( session, query, source, false );
			if ( max > 0 ) {
				query.setFirstResult( first ).setMaxResults( max );
			}
			var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			var rows = new ArrayList<Object[]>();
			switch ( retrieval ) {
				case LIST -> rows.addAll( query.getResultList() );
				case STREAM -> {
					try ( var stream = query.getResultStream() ) {
						stream.forEach( rows::add );
					}
				}
				case SCROLL -> {
					try ( var scroll = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
						assertThat( scroll ).isInstanceOf( ListScrollableResults.class );
						while ( scroll.next() ) {
							rows.add( scroll.get() );
						}
					}
				}
			}
			// Two parents, each with two identical tags: four ordinary query rows.
			assertThat( rows ).hasSize( max == 1 ? 1 : 4 );
			assertThat( inspector.getSqlQueries() ).hasSize( 2 );
			if ( max > 0 ) {
				assertThat( inspector.getSqlQueries().get( 0 ) ).contains( "top " );
			}
			for ( var row : rows ) {
				var parent = (Parent) row[0];
				assertThat( row[1] ).isEqualTo( "same" );
				assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
				assertThat( parent.children ).hasSize( parent.id == 1 ? 2 : 0 );
			}
		} );
	}

	@ParameterizedTest
	@EnumSource(FetchSource.class)
	@RequiresDialect(SybaseASEDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void sybaseSingleEntityPage(FetchSource source, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var outside = session.find( Parent.class, 1 );
			var query = session.createSelectionQuery(
					"from BagParent p"
							+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.children" )
							+ " order by p.id",
					Parent.class
			);
			applyGraph( session, query, source, false );
			query.setFirstResult( 1 ).setMaxResults( 1 );
			var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			try ( var scroll = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
				assertThat( scroll ).isInstanceOf( ListScrollableResults.class );
				assertThat( scroll.next() ).isTrue();
				assertThat( scroll.get().id ).isEqualTo( 2 );
				assertThat( Hibernate.isInitialized( scroll.get().children ) ).isTrue();
				assertThat( scroll.get().children ).isEmpty();
				assertThat( scroll.next() ).isFalse();
			}
			assertThat( inspector.getSqlQueries() ).hasSize( 2 );
			assertThat( Hibernate.isInitialized( outside.children ) ).isFalse();
			inspector.clear();
			assertThat( query.setFirstResult( 10 ).getResultList() ).isEmpty();
			assertThat( inspector.getSqlQueries() ).hasSize( 1 );
			inspector.clear();
			assertThat( query.setMaxResults( 0 ).getResultList() ).isEmpty();
			assertThat( inspector.getSqlQueries() ).isEmpty();
		} );
	}

	private static SelectionQuery<Object[]> children(
			Session session,
			FetchSource source,
			String restriction,
			boolean nested
	) {
		var query = session.createSelectionQuery(
				"select p, c from BagParent p join p.children c"
						+ ( source == FetchSource.GRAPH ? "" : " left join fetch p.children f"
								+ ( nested ? " left join fetch f.detail" : "" ) )
						+ restriction + " order by p.id, c.id",
				Object[].class
		);
		applyGraph( session, query, source, nested );
		return query;
	}

	private static void applyGraph(
			Session session,
			SelectionQuery<?> query,
			FetchSource source,
			boolean nested
	) {
		if ( source != FetchSource.QUERY ) {
			var graph = session.createEntityGraph( Parent.class );
			if ( nested ) {
				graph.addSubgraph( "children" ).addAttributeNodes( "detail" );
			}
			else {
				graph.addAttributeNodes( "children" );
			}
			query.setHint( GraphSemantic.FETCH.getJakartaHintName(), graph );
		}
	}

	private static List<Object[]> read(SelectionQuery<Object[]> query, Retrieval retrieval, boolean nested) {
		var rows = new ArrayList<Object[]>();
		switch ( retrieval ) {
			case LIST -> {
				rows.addAll( query.getResultList() );
				rows.forEach( row -> assertChildren( (Parent) row[0], nested ) );
			}
			case STREAM -> {
				try ( var stream = query.getResultStream() ) {
					stream.forEach( row -> {
						assertChildren( (Parent) row[0], nested );
						rows.add( row );
					} );
				}
			}
			case SCROLL -> {
				try ( var scroll = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
					assertThat( scroll ).isInstanceOf( ListScrollableResults.class );
					while ( scroll.next() ) {
						var row = scroll.get();
						assertChildren( (Parent) row[0], nested );
						rows.add( row );
					}
				}
			}
		}
		return rows;
	}

	private static void assertChildren(Parent parent, boolean nested) {
		assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
		assertThat( parent.children ).extracting( child -> child.id ).containsExactly( 12, 11 );
		if ( nested ) {
			assertThat( parent.children ).allSatisfy( child ->
					assertThat( Hibernate.isInitialized( child.detail ) ).isTrue()
			);
		}
	}

	enum FetchSource { QUERY, GRAPH, BOTH }
	enum Retrieval { LIST, STREAM, SCROLL }

	@Entity(name = "BagParent")
	@Table(name = "bag_fetch_parent")
	@FilterDef(name = "minimumChild", parameters = @ParamDef(name = "minimum", type = Integer.class))
	static class Parent {
		@Id
		int id;
		@Bag
		@OneToMany(mappedBy = "parent")
		@OrderBy("id desc")
		@Filter(name = "minimumChild", condition = "id >= :minimum")
		List<Child> children = new ArrayList<>();
		@Bag
		@ElementCollection
		@CollectionTable(name = "bag_fetch_tag")
		List<String> tags = new ArrayList<>();
	}

	@Entity(name = "BagChild")
	@Table(name = "bag_fetch_child")
	static class Child {
		@Id
		int id;
		@ManyToOne(fetch = FetchType.LAZY)
		Parent parent;
		@ManyToOne(fetch = FetchType.LAZY)
		Detail detail;
	}

	@Entity(name = "BagDetail")
	@Table(name = "bag_fetch_detail")
	static class Detail {
		@Id
		int id;
	}
}
