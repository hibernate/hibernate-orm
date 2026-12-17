package org.hibernate.orm.test.query.resultmapping.dynamic;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Tuple;
import jakarta.persistence.sql.EntityMapping;
import jakarta.persistence.sql.ResultSetMapping;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.query.NativeQuery;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Tests a native query whose compound mapping maps the same entity class
/// several times in one row, each time using different column aliases.
@DomainModel(annotatedClasses = RepeatedEntityResultMappingTests.Grantee.class)
@SessionFactory
public class RepeatedEntityResultMappingTests {

	@BeforeAll
	void setUp(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			session.persist( new Grantee( "STEM", Focus.EDUCATION ) );
			session.persist( new Grantee( "Workforce", Focus.ARTS ) );
			session.persist( new Grantee( "Nursing", Focus.HEALTH ) );
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope factoryScope) {
		factoryScope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21468")
	void testSameEntityMappedMultipleTimes(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			var mapping = ResultSetMapping.compound(
					granteeMapping( "name1", "focus1" ),
					granteeMapping( "name2", "focus2" ),
					granteeMapping( "name3", "focus3" )
			);
			var rows = session.createNativeQuery(
					"select g1.name as name1, g1.focus as focus1,"
							+ " g2.name as name2, g2.focus as focus2,"
							+ " g3.name as name3, g3.focus as focus3"
							+ " from Grantee g1, Grantee g2, Grantee g3"
							+ " where g1.name = :n1 and g2.name = :n2 and g3.name = :n3",
					mapping
			)
					.setParameter( "n1", "STEM" )
					.setParameter( "n2", "Workforce" )
					.setParameter( "n3", "Nursing" )
					.getResultList();

			assertThat( rows ).hasSize( 1 );
			var row = rows.get( 0 );
			assertThat( row ).hasSize( 3 );
			assertThat( ( (Grantee) row[0] ).name ).isEqualTo( "STEM" );
			assertThat( ( (Grantee) row[1] ).name ).isEqualTo( "Workforce" );
			assertThat( ( (Grantee) row[2] ).name ).isEqualTo( "Nursing" );
			assertThat( ( (Grantee) row[1] ).focus ).isEqualTo( Focus.ARTS );
			assertThat( ( (Grantee) row[2] ).focus ).isEqualTo( Focus.HEALTH );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21468")
	void testSameEntityMappedMultipleTimesInTuple(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			var mapping = ResultSetMapping.tuple(
					granteeMapping( "name1", "focus1" ),
					granteeMapping( "name2", "focus2" ),
					granteeMapping( "name3", "focus3" )
			);
			var rows = createThreeGranteeQuery( session, mapping ).getResultList();

			assertThat( rows ).hasSize( 1 );
			var tuple = (Tuple) rows.get( 0 );
			assertThat( tuple.getElements() ).hasSize( 3 );
			assertThat( ( (Grantee) tuple.get( 0 ) ).name ).isEqualTo( "STEM" );
			assertThat( ( (Grantee) tuple.get( 1 ) ).name ).isEqualTo( "Workforce" );
			assertThat( ( (Grantee) tuple.get( 2 ) ).name ).isEqualTo( "Nursing" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21468")
	void testSameEntityMappedMultipleTimesNestedInConstructor(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			// the entity mappings are spread over different nesting levels
			var mapping = ResultSetMapping.tuple(
					granteeMapping( "name1", "focus1" ),
					ResultSetMapping.constructor(
							GranteePair.class,
							granteeMapping( "name2", "focus2" ),
							granteeMapping( "name3", "focus3" )
					)
			);
			var rows = createThreeGranteeQuery( session, mapping ).getResultList();

			assertThat( rows ).hasSize( 1 );
			var tuple = (Tuple) rows.get( 0 );
			assertThat( tuple.getElements() ).hasSize( 2 );
			assertThat( ( (Grantee) tuple.get( 0 ) ).name ).isEqualTo( "STEM" );
			var pair = (GranteePair) tuple.get( 1 );
			assertThat( pair.first().name ).isEqualTo( "Workforce" );
			assertThat( pair.first().focus ).isEqualTo( Focus.ARTS );
			assertThat( pair.second().name ).isEqualTo( "Nursing" );
			assertThat( pair.second().focus ).isEqualTo( Focus.HEALTH );
		} );
	}

	private static NativeQuery<?> createThreeGranteeQuery(
			SessionImplementor session,
			jakarta.persistence.sql.ResultSetMapping<?> mapping) {
		return session.createNativeQuery(
						"select g1.name as name1, g1.focus as focus1,"
								+ " g2.name as name2, g2.focus as focus2,"
								+ " g3.name as name3, g3.focus as focus3"
								+ " from Grantee g1, Grantee g2, Grantee g3"
								+ " where g1.name = :n1 and g2.name = :n2 and g3.name = :n3",
						mapping
				)
				.setParameter( "n1", "STEM" )
				.setParameter( "n2", "Workforce" )
				.setParameter( "n3", "Nursing" );
	}

	private static EntityMapping<Grantee> granteeMapping(String nameColumn, String focusColumn) {
		return ResultSetMapping.entity(
				Grantee.class,
				ResultSetMapping.field( Grantee.class, String.class, "name", nameColumn ),
				ResultSetMapping.field( Grantee.class, Focus.class, "focus", focusColumn )
		);
	}

	public record GranteePair(Grantee first, Grantee second) {
	}

	public enum Focus {
		ARTS,
		EDUCATION,
		HEALTH
	}

	@Entity(name = "Grantee")
	public static class Grantee {
		@Id
		String name;

		@Enumerated(EnumType.STRING)
		Focus focus;

		public Grantee() {
		}

		public Grantee(String name, Focus focus) {
			this.name = name;
			this.focus = focus;
		}
	}
}
