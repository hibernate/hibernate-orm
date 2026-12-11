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
 * Test for HHH-20884: the referenced entity inherits its composite {@code @EmbeddedId}
 * from a grandparent (two levels up) in a JOINED hierarchy. This exercises the
 * multi-level walk up the inheritance hierarchy in
 * {@code InheritanceState.hasIdClassOrEmbeddedId()}.
 */
@JiraKey("HHH-20884")
@DomainModel(
		annotatedClasses = {
				MultiLevelJoinedInheritanceCompositeIdTest.Cid.class,
				MultiLevelJoinedInheritanceCompositeIdTest.Level0.class,
				MultiLevelJoinedInheritanceCompositeIdTest.Level1.class,
				MultiLevelJoinedInheritanceCompositeIdTest.Level2.class,
				MultiLevelJoinedInheritanceCompositeIdTest.OtherEntity.class,
				MultiLevelJoinedInheritanceCompositeIdTest.RefEntity.class
		}
)
@SessionFactory
public class MultiLevelJoinedInheritanceCompositeIdTest {

	@Test
	public void testBootstrapAndPersist(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Level2 leaf = new Level2();
			leaf.setCid( new Cid( 1, 1 ) );
			leaf.setData( "leaf" );

			OtherEntity other = new OtherEntity();
			other.setId( new Cid( 1, 2 ) );

			session.persist( leaf );
			session.persist( other );
		} );

		scope.inTransaction( session -> {
			Level2 found = session.find( Level2.class, new Cid( 1, 1 ) );
			assert found != null;
			assert "leaf".equals( found.getData() );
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

	@Entity(name = "Level0")
	@Inheritance(strategy = InheritanceType.JOINED)
	@DiscriminatorColumn(name = "def_type_id", discriminatorType = DiscriminatorType.INTEGER)
	public static abstract class Level0 {
		@EmbeddedId
		private Cid cid;

		public Cid getCid() {
			return cid;
		}

		public void setCid(Cid cid) {
			this.cid = cid;
		}
	}

	@Entity(name = "Level1")
	@DiscriminatorValue("1")
	public static abstract class Level1 extends Level0 {
		private String middle;
	}

	@Entity(name = "Level2")
	@DiscriminatorValue("2")
	public static class Level2 extends Level1 {
		private String data;

		public String getData() {
			return data;
		}

		public void setData(String data) {
			this.data = data;
		}
	}

	@Entity(name = "OtherEntity")
	public static class OtherEntity {
		@EmbeddedId
		private Cid id;

		public Cid getId() {
			return id;
		}

		public void setId(Cid id) {
			this.id = id;
		}
	}

	@IdClass(RefEntity.PKey.class)
	@Entity(name = "RefEntity")
	public static class RefEntity implements Serializable {
		@Id
		@ManyToOne
		private Level2 leaf;

		@Id
		@ManyToOne
		private OtherEntity other;

		public static class PKey implements Serializable {
			private Cid leaf;
			private Cid other;
		}
	}
}
