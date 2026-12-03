package org.hibernate.orm.test.columntransformer;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read expression of a {@link ColumnTransformer} on a column of an
 * {@link Embeddable} must be qualified with the table alias, just like
 * one on a column of the entity itself, or else a self-join is ambiguous.
 */
@DomainModel(annotatedClasses = EmbeddedColumnTransformerSelfJoinTest.Log.class)
@SessionFactory
@JiraKey("HHH-20354")
public class EmbeddedColumnTransformerSelfJoinTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Log parent = new Log( "p1", "parent@example.com" );
			final Log child = new Log( "c1", "child@example.com" );
			parent.children.add( child );
			session.persist( parent );
			session.persist( child );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testJoinFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Log parent = session.createSelectionQuery(
					"from Log l left join fetch l.children where l.id = 'p1'",
					Log.class
			).getSingleResult();
			assertThat( parent.contact.email ).isEqualTo( "PARENT@EXAMPLE.COM" );
			assertThat( parent.children ).hasSize( 1 );
			assertThat( parent.children.get( 0 ).contact.email ).isEqualTo( "CHILD@EXAMPLE.COM" );
		} );
	}

	@Test
	public void testStringLiteralAndOverlappingFunctionName(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Log parent = session.createSelectionQuery(
					"from Log l left join fetch l.children where l.id = 'p1'",
					Log.class
			).getSingleResult();
			assertThat( parent.contact.note ).isEqualTo( "no note" );
			assertThat( parent.contact.low ).isEqualTo( "abc" );
			assertThat( parent.children.get( 0 ).contact.note ).isEqualTo( "no note" );
			assertThat( parent.children.get( 0 ).contact.low ).isEqualTo( "abc" );
		} );
	}

	@Entity(name = "Log")
	public static class Log {
		@Id
		String id;

		@Embedded
		Contact contact;

		@OneToMany
		@JoinColumn(name = "parent_id")
		List<Log> children = new ArrayList<>();

		Log() {
		}

		Log(String id, String email) {
			this.id = id;
			this.contact = new Contact( email );
		}
	}

	@Embeddable
	public static class Contact {
		@Column(name = "email")
		@ColumnTransformer(read = "upper(email)")
		String email;

		@Column(name = "note")
		@ColumnTransformer(read = "coalesce(note, 'no note')")
		String note;

		@Column(name = "low")
		@ColumnTransformer(read = "lower(low)")
		String low;

		Contact() {
		}

		Contact(String email) {
			this.email = email;
			this.low = "ABC";
		}
	}
}
