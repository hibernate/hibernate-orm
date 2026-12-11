package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A non-entity root stays inside the derived table, whichever root comes first.
@DomainModel(annotatedClasses = {
		CollectionFetchNonEntityRootPaginationTest.Writer.class,
		CollectionFetchNonEntityRootPaginationTest.Novel.class
})
@ServiceRegistry(settings = @Setting(name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH, value = "true"))
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
class CollectionFetchNonEntityRootPaginationTest {
	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 3; id++ ) {
				var writer = new Writer();
				writer.id = id;
				session.persist( writer );
				for ( int n = 1; n <= id + 1; n++ ) {
					var novel = new Novel();
					novel.id = id * 10 + n;
					novel.writer = writer;
					session.persist( novel );
				}
			}
		} );
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@CsvSource({ "false,false", "true,false", "false,true", "true,true" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void rootOrder(boolean derivedFirst, boolean cte, SessionFactoryScope scope) {
		var prefix = cte ? "with ids as (select x.id as id from Writer x) " : "";
		var derived = cte ? "ids d" : "(select x.id as id from Writer x) d";
		var entity = "Writer w left join fetch w.novels";
		var hql = prefix + "select w, d.id from "
				+ ( derivedFirst ? derived + ", " + entity : entity + ", " + derived )
				+ " order by w.id, d.id";
		assertPage( scope, hql );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsGenerateSeries.class)
	void functionRoot(boolean functionFirst, SessionFactoryScope scope) {
		var function = "generate_series(1, 3) d";
		var entity = "Writer w left join fetch w.novels";
		var hql = "select w, d from "
				+ ( functionFirst ? function + ", " + entity : entity + ", " + function )
				+ " order by w.id, d";
		assertPage( scope, hql );
	}

	private static void assertPage(SessionFactoryScope scope, String hql) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			for ( boolean stream : new boolean[] { false, true } ) {
				scope.inTransaction( session -> {
					var query = session.createSelectionQuery( hql, Object[].class )
							.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
							.setFirstResult( 2 ).setMaxResults( 4 );
					if ( stream ) {
						try ( var results = query.getResultStream() ) {
							assertRows( results.toList() );
						}
					}
					else {
						assertRows( query.getResultList() );
					}
				} );
			}
		}
	}

	private static void assertRows(List<Object[]> rows) {
		assertEquals(
				List.of( "1:3", "2:1", "2:2", "2:3" ),
				rows.stream().map( row -> ( (Writer) row[0] ).id + ":" + row[1] ).toList()
		);
		for ( var row : rows ) {
			var writer = (Writer) row[0];
			assertTrue( Hibernate.isInitialized( writer.novels ) );
			assertEquals( writer.id + 1, writer.novels.size() );
		}
	}

	@Entity(name = "Writer")
	static class Writer {
		@Id
		int id;
		@OneToMany(mappedBy = "writer")
		Set<Novel> novels = new HashSet<>();
	}

	@Entity(name = "Novel")
	static class Novel {
		@Id
		int id;
		@ManyToOne
		Writer writer;
	}
}
