package org.hibernate.orm.test.polymorphic;

import java.util.List;

import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.MappedSuperclass;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A query on a {@link MappedSuperclass} is split into one query per root entity.
 * An entity whose direct supertype is a mapped superclass that itself extends a
 * matching entity is already covered by that entity's query, so it must not
 * become a root of its own.
 */
@DomainModel(
		annotatedClasses = {
				MappedSuperclassPolymorphicRootTest.Granny.class,
				MappedSuperclassPolymorphicRootTest.Other.class,
				MappedSuperclassPolymorphicRootTest.Mother.class,
				MappedSuperclassPolymorphicRootTest.Daughter.class,
				MappedSuperclassPolymorphicRootTest.GrandDaughter.class
		}
)
@SessionFactory(useCollectingStatementInspector = true)
@JiraKey("HHH-21249")
public class MappedSuperclassPolymorphicRootTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Granny( 1L ) );
			session.persist( new Other( 2L ) );
			session.persist( new Mother( 3L ) );
			session.persist( new Daughter( 4L ) );
			session.persist( new GrandDaughter( 5L ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testCountOnTopMappedSuperclass(SessionFactoryScope scope) {
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			inspector.clear();
			// one count per root entity: the Granny hierarchy and Other
			final List<Long> counts =
					session.createQuery( "select count(*) from " + Ancestor.class.getName(), Long.class )
							.getResultList();
			assertThat( counts ).containsExactlyInAnyOrder( 4L, 1L );
			inspector.assertExecutedCount( 2 );
		} );
	}

	@Test
	public void testSelectOnTopMappedSuperclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Ancestor> results =
					session.createQuery( "from " + Ancestor.class.getName(), Ancestor.class ).getResultList();
			assertThat( results ).extracting( Ancestor::getId ).containsExactlyInAnyOrder( 1L, 2L, 3L, 4L, 5L );
		} );
	}

	@Test
	public void testCountOnIntermediateMappedSuperclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Long count = session.createQuery( "select count(*) from " + Child.class.getName(), Long.class )
					.getSingleResult();
			assertThat( count ).isEqualTo( 2L );
		} );
	}

	@MappedSuperclass
	public static abstract class Ancestor {
		@Id
		private Long id;

		protected Ancestor() {
		}

		protected Ancestor(Long id) {
			this.id = id;
		}

		public Long getId() {
			return id;
		}
	}

	@Entity(name = "Granny")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class Granny extends Ancestor {
		public Granny() {
		}

		public Granny(Long id) {
			super( id );
		}
	}

	@Entity(name = "Other")
	public static class Other extends Ancestor {
		public Other() {
		}

		public Other(Long id) {
			super( id );
		}
	}

	@Entity(name = "Mother")
	public static class Mother extends Granny {
		public Mother() {
		}

		public Mother(Long id) {
			super( id );
		}
	}

	@MappedSuperclass
	public static abstract class Child extends Mother {
		protected Child() {
		}

		protected Child(Long id) {
			super( id );
		}
	}

	@Entity(name = "Daughter")
	public static class Daughter extends Child {
		public Daughter() {
		}

		public Daughter(Long id) {
			super( id );
		}
	}

	@Entity(name = "GrandDaughter")
	public static class GrandDaughter extends Daughter {
		public GrandDaughter() {
		}

		public GrandDaughter(Long id) {
			super( id );
		}
	}
}
