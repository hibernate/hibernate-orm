package org.hibernate.orm.test.inheritance;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import java.io.Serializable;

/**
 * Test for HHH-20884: Verifies that an {@code @IdClass} entity with an
 * {@code @Id @ManyToOne} association to a JOINED-inheritance entity whose
 * composite identifier is <em>inherited</em> from its root entity works for
 * composite identifiers with three columns, i.e. that the fix scales to
 * N-column identifiers.
 */
@JiraKey("HHH-20884")
@DomainModel(
		annotatedClasses = {
				JoinedInheritanceWithThreeColumnCompositeIdTest.TripleId.class,
				JoinedInheritanceWithThreeColumnCompositeIdTest.BaseEntity.class,
				JoinedInheritanceWithThreeColumnCompositeIdTest.DerivedEntity.class,
				JoinedInheritanceWithThreeColumnCompositeIdTest.SimpleEntity.class,
				JoinedInheritanceWithThreeColumnCompositeIdTest.RefEntity.class
		}
)
@SessionFactory
public class JoinedInheritanceWithThreeColumnCompositeIdTest {

	@Test
	public void testThreeColumnCompositeId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			DerivedEntity derived = new DerivedEntity();
			derived.setId( new TripleId( 1, 2, 3 ) );
			derived.setName( "Derived" );

			SimpleEntity simple = new SimpleEntity();
			simple.setId( new TripleId( 4, 5, 6 ) );

			session.persist( derived );
			session.persist( simple );
		} );

		scope.inTransaction( session -> {
			DerivedEntity found = session.find( DerivedEntity.class, new TripleId( 1, 2, 3 ) );
			assert found != null;
			assert "Derived".equals( found.getName() );
		} );
	}

	@Embeddable
	public static class TripleId implements Serializable {
		private Integer part1;
		private Integer part2;
		private Integer part3;

		public TripleId() {
		}

		public TripleId(Integer part1, Integer part2, Integer part3) {
			this.part1 = part1;
			this.part2 = part2;
			this.part3 = part3;
		}

		public Integer getPart1() {
			return part1;
		}

		public void setPart1(Integer part1) {
			this.part1 = part1;
		}

		public Integer getPart2() {
			return part2;
		}

		public void setPart2(Integer part2) {
			this.part2 = part2;
		}

		public Integer getPart3() {
			return part3;
		}

		public void setPart3(Integer part3) {
			this.part3 = part3;
		}
	}

	@Entity(name = "BaseEntityTriple")
	@Inheritance(strategy = InheritanceType.JOINED)
	@DiscriminatorColumn(name = "def_type_id", discriminatorType = DiscriminatorType.INTEGER)
	public static abstract class BaseEntity {
		@EmbeddedId
		private TripleId id;

		private String name;

		public TripleId getId() {
			return id;
		}

		public void setId(TripleId id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "DerivedEntityTriple")
	@DiscriminatorValue("1")
	// No explicit @PrimaryKeyJoinColumns - implicit mapping, composite id inherited from BaseEntity
	public static class DerivedEntity extends BaseEntity {
	}

	@Entity(name = "SimpleEntityTriple")
	public static class SimpleEntity {
		@EmbeddedId
		private TripleId id;

		public TripleId getId() {
			return id;
		}

		public void setId(TripleId id) {
			this.id = id;
		}
	}

	@IdClass(RefEntity.PKey.class)
	@Entity(name = "RefEntityTriple")
	public static class RefEntity implements Serializable {
		@Id
		@ManyToOne
		private DerivedEntity derived;

		@Id
		@ManyToOne
		private SimpleEntity simple;

		public DerivedEntity getDerived() {
			return derived;
		}

		public void setDerived(DerivedEntity derived) {
			this.derived = derived;
		}

		public SimpleEntity getSimple() {
			return simple;
		}

		public void setSimple(SimpleEntity simple) {
			this.simple = simple;
		}

		public static class PKey implements Serializable {
			private TripleId derived;
			private TripleId simple;

			public TripleId getDerived() {
				return derived;
			}

			public void setDerived(TripleId derived) {
				this.derived = derived;
			}

			public TripleId getSimple() {
				return simple;
			}

			public void setSimple(TripleId simple) {
				this.simple = simple;
			}
		}
	}
}
