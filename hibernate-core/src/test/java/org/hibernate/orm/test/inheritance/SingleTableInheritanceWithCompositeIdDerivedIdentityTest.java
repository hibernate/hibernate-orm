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
 * Test for HHH-20884: the same derived-identity scenario, but with
 * {@link InheritanceType#SINGLE_TABLE} inheritance, to confirm the fix is not
 * specific to JOINED inheritance. The composite {@code @EmbeddedId} is declared
 * on the root entity and inherited by the subclass referenced via {@code @Id @ManyToOne}.
 */
@JiraKey("HHH-20884")
@DomainModel(
		annotatedClasses = {
				SingleTableInheritanceWithCompositeIdDerivedIdentityTest.Cid.class,
				SingleTableInheritanceWithCompositeIdDerivedIdentityTest.ParentS.class,
				SingleTableInheritanceWithCompositeIdDerivedIdentityTest.EntityAS.class,
				SingleTableInheritanceWithCompositeIdDerivedIdentityTest.EntityBS.class,
				SingleTableInheritanceWithCompositeIdDerivedIdentityTest.EntityCS.class
		}
)
@SessionFactory
public class SingleTableInheritanceWithCompositeIdDerivedIdentityTest {

	@Test
	public void testBootstrapAndPersist(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			EntityAS a = new EntityAS();
			a.setCid( new Cid( 1, 1 ) );
			a.setValueA( "a" );

			EntityBS b = new EntityBS();
			b.setId( new Cid( 1, 2 ) );

			session.persist( a );
			session.persist( b );
		} );

		scope.inTransaction( session -> {
			EntityAS found = session.find( EntityAS.class, new Cid( 1, 1 ) );
			assert found != null;
			assert "a".equals( found.getValueA() );
		} );
	}

	@Embeddable
	public static class Cid implements Serializable {
		private Integer project;
		private Integer id;

		public Cid() {
		}

		public Cid(Integer project, Integer id) {
			this.project = project;
			this.id = id;
		}
	}

	@Entity(name = "ParentS")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	@DiscriminatorColumn(name = "def_type_id", discriminatorType = DiscriminatorType.INTEGER)
	public static abstract class ParentS {
		@EmbeddedId
		private Cid cid;

		public Cid getCid() {
			return cid;
		}

		public void setCid(Cid cid) {
			this.cid = cid;
		}
	}

	@Entity(name = "EntityAS")
	@DiscriminatorValue("1")
	public static class EntityAS extends ParentS {
		private String valueA;

		public String getValueA() {
			return valueA;
		}

		public void setValueA(String valueA) {
			this.valueA = valueA;
		}
	}

	@Entity(name = "EntityBS")
	public static class EntityBS {
		@EmbeddedId
		private Cid id;

		public Cid getId() {
			return id;
		}

		public void setId(Cid id) {
			this.id = id;
		}
	}

	@IdClass(EntityCS.PKey.class)
	@Entity(name = "EntityCS")
	public static class EntityCS implements Serializable {
		@Id
		@ManyToOne
		private EntityAS entityA;

		@Id
		@ManyToOne
		private EntityBS entityB;

		public static class PKey implements Serializable {
			private Cid entityA;
			private Cid entityB;
		}
	}
}
