package org.hibernate.orm.test.query.resultmapping.dynamic;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EntityResult;
import jakarta.persistence.FieldResult;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.SqlResultSetMapping;
import jakarta.persistence.Tuple;
import jakarta.persistence.sql.EntityMapping;
import jakarta.persistence.sql.ResultSetMapping;
import org.hibernate.LockMode;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.query.NativeQuery;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Tests a native query whose compound mapping maps the same entity class
/// several times in one row, each time using different column aliases.
@DomainModel(annotatedClasses = RepeatedEntityResultMappingTests.Grantee.class)
@SessionFactory
public class RepeatedEntityResultMappingTests {

	@BeforeEach
	void setUp(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			session.persist( new Grantee( "STEM", Focus.EDUCATION ) );
			session.persist( new Grantee( "Workforce", Focus.ARTS ) );
			session.persist( new Grantee( "Nursing", Focus.HEALTH ) );
		} );
	}

	@AfterEach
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

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21468")
	void testRepeatedEntityResultsByName(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			var row = session.createNativeQuery( TWO_GRANTEES, "twoGrantees", Object[].class )
					.getSingleResult();
			assertThat( row ).extracting( value -> ( (Grantee) value ).name )
					.containsExactly( "STEM", "Workforce" );
			assertThat( row ).extracting( value -> ( (Grantee) value ).focus )
					.containsExactly( Focus.EDUCATION, Focus.ARTS );
		} );
	}

	private static final String TWO_GRANTEES = "select g1.name as name1, g1.focus as focus1,"
			+ " g2.name as name2, g2.focus as focus2 from Grantee g1, Grantee g2"
			+ " where g1.name = 'STEM' and g2.name = 'Workforce'";

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21468")
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = "FOR UPDATE requires a cursor")
	@SkipForDialect(dialectClass = DB2Dialect.class, reason = "FOR UPDATE requires an updatable cursor")
	@SkipForDialect(dialectClass = InformixDialect.class, reason = "FOR UPDATE requires an updatable cursor")
	void testTupleLockModes(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			var mapping = ResultSetMapping.tuple(
					granteeMapping( "name1", "focus1" ).withLockMode( LockModeType.PESSIMISTIC_WRITE ),
					granteeMapping( "name2", "focus2" ).withLockMode( LockModeType.PESSIMISTIC_READ )
			);
			var tuple = session.createNativeQuery( TWO_GRANTEES + " for update", mapping ).getSingleResult();
			assertLockModes( session, tuple.get( 0 ), tuple.get( 1 ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21468")
	@SkipForDialect(dialectClass = SQLServerDialect.class, reason = "FOR UPDATE requires a cursor")
	@SkipForDialect(dialectClass = DB2Dialect.class, reason = "FOR UPDATE requires an updatable cursor")
	@SkipForDialect(dialectClass = InformixDialect.class, reason = "FOR UPDATE requires an updatable cursor")
	void testCompoundLockModes(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( session -> {
			var mapping = ResultSetMapping.compound(
					granteeMapping( "name1", "focus1" ).withLockMode( LockModeType.PESSIMISTIC_WRITE ),
					granteeMapping( "name2", "focus2" ).withLockMode( LockModeType.PESSIMISTIC_READ )
			);
			var row = session.createNativeQuery( TWO_GRANTEES + " for update", mapping ).getSingleResult();
			assertLockModes( session, row[0], row[1] );
		} );
	}

	private static void assertLockModes(SessionImplementor session, Object first, Object second) {
		assertThat( ( (Grantee) first ).name ).isEqualTo( "STEM" );
		assertThat( ( (Grantee) second ).name ).isEqualTo( "Workforce" );
		assertThat( session.getCurrentLockMode( second ) ).isEqualTo( LockMode.PESSIMISTIC_READ );
		assertThat( session.getCurrentLockMode( first ) ).isEqualTo( LockMode.PESSIMISTIC_WRITE );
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
	@SqlResultSetMapping(name = "twoGrantees", entities = {
			@EntityResult(entityClass = Grantee.class, fields = {
					@FieldResult(name = "name", column = "name1"),
					@FieldResult(name = "focus", column = "focus1")
			}),
			@EntityResult(entityClass = Grantee.class, fields = {
					@FieldResult(name = "name", column = "name2"),
					@FieldResult(name = "focus", column = "focus2")
			})
	})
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
