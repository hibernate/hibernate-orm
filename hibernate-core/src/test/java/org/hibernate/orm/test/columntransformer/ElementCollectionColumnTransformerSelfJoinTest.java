package org.hibernate.orm.test.columntransformer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read expression of a {@link ColumnTransformer} on the column of a basic
 * {@link ElementCollection} must be qualified with the table alias, or else
 * joining the collection twice is ambiguous.
 */
@DomainModel(annotatedClasses = ElementCollectionColumnTransformerSelfJoinTest.Owner.class)
@SessionFactory
@JiraKey("HHH-20354")
public class ElementCollectionColumnTransformerSelfJoinTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = new Owner( 1L );
			owner.emails.add( "a@example.com" );
			session.persist( owner );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testJoinTwice(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Object[]> rows = session.createSelectionQuery(
					"select e1, e2 from Owner o join o.emails e1 join o.emails e2",
					Object[].class
			).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 ) ).containsExactly( "A@EXAMPLE.COM", "A@EXAMPLE.COM" );
		} );
	}

	@Entity(name = "Owner")
	public static class Owner {
		@Id
		Long id;

		@ElementCollection
		@CollectionTable(name = "owner_email")
		@Column(name = "email")
		@ColumnTransformer(read = "upper(email)")
		Set<String> emails = new HashSet<>();

		Owner() {
		}

		Owner(Long id) {
			this.id = id;
		}
	}
}
