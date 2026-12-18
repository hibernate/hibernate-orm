package org.hibernate.orm.test.query.hql;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.type.SqlTypes.LONG32VARCHAR;

@DomainModel(annotatedClasses = LongTextComparisonTest.TextEntity.class)
@SessionFactory
class LongTextComparisonTest {

	@BeforeAll
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new TextEntity( 1, "abc", "abc" ) );
			session.persist( new TextEntity( 2, "a%c", "a%c" ) );
			session.persist( new TextEntity( 3, "a_c", "a_c" ) );
			session.persist( new TextEntity( 4, "a\\c", "a\\c" ) );
			session.persist( new TextEntity( 5, "xyz", "xyz" ) );
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21488")
	void testEqualsLong32Varchar(SessionFactoryScope scope) {
		assertEquals( scope, "from TextEntity e where e.text = :value", "abc", 1 );
		assertEquals( scope, "from TextEntity e where :value = e.text", "abc", 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21488")
	void testEqualsLongColumnLength(SessionFactoryScope scope) {
		assertEquals( scope, "from TextEntity e where e.longText = :value", "abc", 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21488")
	void testEqualsDoesNotInterpretPatternCharacters(SessionFactoryScope scope) {
		assertEquals( scope, "from TextEntity e where e.text = :value", "a%c", 2 );
		assertEquals( scope, "from TextEntity e where e.text = :value", "a_c", 3 );
		assertEquals( scope, "from TextEntity e where e.text = :value", "a\\c", 4 );
		assertEquals( scope, "from TextEntity e where e.text = :value", "a", null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21488")
	void testNotEquals(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final List<Integer> ids = session.createQuery(
					"select e.id from TextEntity e where e.text <> :value order by e.id",
					Integer.class
			).setParameter( "value", "abc" ).getResultList();
			assertThat( ids ).containsExactly( 2, 3, 4, 5 );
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
		String text;

		@Column(length = 40000)
		String longText;

		TextEntity() {
		}

		TextEntity(Integer id, String text, String longText) {
			this.id = id;
			this.text = text;
			this.longText = longText;
		}
	}
}
