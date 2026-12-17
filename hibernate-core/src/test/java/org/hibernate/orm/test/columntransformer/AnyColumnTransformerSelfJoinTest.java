package org.hibernate.orm.test.columntransformer;

import java.util.List;

import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read expression of a {@link ColumnTransformer} on the discriminator
 * column of an {@link Any} mapping must be qualified with the table alias,
 * or else a self-join is ambiguous.
 */
@DomainModel(annotatedClasses = {
		AnyColumnTransformerSelfJoinTest.Target.class,
		AnyColumnTransformerSelfJoinTest.Holder.class
})
@SessionFactory
@JiraKey("HHH-20354")
public class AnyColumnTransformerSelfJoinTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Target target = new Target( 1L );
			session.persist( target );
			session.persist( new Holder( 1L, target ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testSelfJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Object[]> rows = session.createSelectionQuery(
					"select h1.ref, h2.ref from Holder h1 join Holder h2 on h1.id = h2.id",
					Object[].class
			).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 )[0] ).isInstanceOf( Target.class );
			assertThat( ( (Target) rows.get( 0 )[1] ).id ).isEqualTo( 1L );
		} );
	}

	@Entity(name = "Target")
	public static class Target {
		@Id
		Long id;

		Target() {
		}

		Target(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Holder")
	public static class Holder {
		@Id
		Long id;

		@Any
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "T", entity = Target.class)
		@Column(name = "ref_type")
		@JoinColumn(name = "ref_id")
		@ColumnTransformer(forColumn = "ref_type", read = "upper(ref_type)")
		Object ref;

		Holder() {
		}

		Holder(Long id, Object ref) {
			this.id = id;
			this.ref = ref;
		}
	}
}
