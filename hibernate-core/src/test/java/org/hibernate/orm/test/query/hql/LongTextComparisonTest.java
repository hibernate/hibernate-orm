package org.hibernate.orm.test.query.hql;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.type.SqlTypes.LONG32VARCHAR;

@DomainModel(annotatedClasses = LongTextComparisonTest.TextEntity.class)
@SessionFactory
@SkipForDialect(dialectClass = InformixDialect.class, reason = "Blobs are not allowed in this expression")
class LongTextComparisonTest {

	@BeforeAll
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new TextEntity( 1, "abc", "abc" ) );
			session.persist( new TextEntity( 2, "a%c", "a%c" ) );
			session.persist( new TextEntity( 3, "a_c", "a_c" ) );
			session.persist( new TextEntity( 4, "a\\c", "a\\c" ) );
			session.persist( new TextEntity( 5, "xyz", "xyz" ) );
			session.persist( new TextEntity( 6, "a[b]c", "a[b]c" ) );
			session.persist( new TextEntity( 7, "a^c", "a^c" ) );
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21488")
	void testEqualsLong32Varchar(SessionFactoryScope scope) {
		assertEquals( scope, "from TextEntity e where e.long32Value = :value", "abc", 1 );
		assertEquals( scope, "from TextEntity e where :value = e.long32Value", "abc", 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21488")
	void testEqualsLongColumnLength(SessionFactoryScope scope) {
		assertEquals( scope, "from TextEntity e where e.longLengthValue = :value", "abc", 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21488")
	void testEqualsDoesNotInterpretPatternCharacters(SessionFactoryScope scope) {
		assertEquals( scope, "from TextEntity e where e.long32Value = :value", "a%c", 2 );
		assertEquals( scope, "from TextEntity e where e.long32Value = :value", "a_c", 3 );
		assertEquals( scope, "from TextEntity e where e.long32Value = :value", "a\\c", 4 );
		assertEquals( scope, "from TextEntity e where e.long32Value = :value", "a", null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21489")
	void testEqualsDoesNotInterpretBracketPatternCharacters(SessionFactoryScope scope) {
		// Sybase ASE treats [b] as a character range, which would also match "abc"
		assertEquals( scope, "from TextEntity e where e.long32Value = :value", "a[b]c", 6 );
		assertEquals( scope, "from TextEntity e where e.long32Value = :value", "a^c", 7 );
		assertEquals( scope, "from TextEntity e where e.longLengthValue = :value", "a%c", 2 );
		assertEquals( scope, "from TextEntity e where e.longLengthValue = :value", "a[b]c", 6 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21489")
	void testInList(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final List<Integer> ids = session.createQuery(
					"select e.id from TextEntity e where e.long32Value in (:v1, :v2) order by e.id",
					Integer.class
			).setParameter( "v1", "a%c" ).setParameter( "v2", "a_c" ).getResultList();
			assertThat( ids ).containsExactly( 2, 3 );
			final List<Integer> notIds = session.createQuery(
					"select e.id from TextEntity e where e.long32Value not in (:v1, :v2) order by e.id",
					Integer.class
			).setParameter( "v1", "a%c" ).setParameter( "v2", "a_c" ).getResultList();
			assertThat( notIds ).containsExactly( 1, 4, 5, 6, 7 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21489")
	void testDistinctFrom(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final List<Integer> same = session.createQuery(
					"select e.id from TextEntity e where e.long32Value is not distinct from :value order by e.id",
					Integer.class
			).setParameter( "value", "a%c" ).getResultList();
			assertThat( same ).containsExactly( 2 );
			final List<Integer> different = session.createQuery(
					"select e.id from TextEntity e where e.long32Value is distinct from :value order by e.id",
					Integer.class
			).setParameter( "value", "a_c" ).getResultList();
			assertThat( different ).containsExactly( 1, 2, 4, 5, 6, 7 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21489")
	void testNotEquals(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final List<Integer> ids = session.createQuery(
					"select e.id from TextEntity e where e.long32Value <> :value order by e.id",
					Integer.class
			).setParameter( "value", "abc" ).getResultList();
			assertThat( ids ).containsExactly( 2, 3, 4, 5, 6, 7 );
		} );
	}

	private static void assertEquals(SessionFactoryScope scope, String hql, String value, Integer expectedId) {
		scope.inSession( session -> {
			final List<Integer> ids = session.createQuery( "select e.id " + hql, Integer.class )
					.setParameter( "value", value )
					.getResultList();
			if ( expectedId == null ) {
				assertThat( ids ).isEmpty();
			}
			else {
				assertThat( ids ).containsExactly( expectedId );
			}
		} );
	}

	@Entity(name = "TextEntity")
	static class TextEntity {
		@Id
		Integer id;

		@JdbcTypeCode(LONG32VARCHAR)
		String long32Value;

		@Column(length = 40000)
		String longLengthValue;

		TextEntity() {
		}

		TextEntity(Integer id, String long32Value, String longLengthValue) {
			this.id = id;
			this.long32Value = long32Value;
			this.longLengthValue = longLengthValue;
		}
	}
}
