package org.hibernate.orm.test.annotations.derivedidentities;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.CascadeType.ALL;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two entities with a {@code @MapsId} {@code @EmbeddedId} are mapped to the same table, so the
 * {@code @MapsId} column is also the join column of another {@code @ManyToOne}. Updating or
 * deleting one of them must still restrict on that column.
 */
@JiraKey("HHH-20382")
@DomainModel(annotatedClasses = {
		MapsIdSharedTableTest.ParentEntityB.class,
		MapsIdSharedTableTest.ChildEntityB.class,
		MapsIdSharedTableTest.ChildEntityA.class,
		MapsIdSharedTableTest.ParentEntityA.class
})
@SessionFactory
public class MapsIdSharedTableTest {

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			ParentEntityA parent = new ParentEntityA( "id" );
			parent.addChild( new ChildEntityA( parent ) );
			session.persist( parent );
		} );
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void updateChild(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			ParentEntityA parent = session.find( ParentEntityA.class, "id" );
			parent.getChildren().forEach( child -> child.setFlag( true ) );
		} );
		scope.inTransaction( session -> {
			ParentEntityA parent = session.find( ParentEntityA.class, "id" );
			assertThat( parent.getChildren() ).singleElement()
					.satisfies( child -> assertThat( child.isFlag() ).isTrue() );
		} );
	}

	@Test
	void deleteChild(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			ParentEntityA parent = session.find( ParentEntityA.class, "id" );
			ChildEntityA child = parent.getChildren().iterator().next();
			parent.getChildren().remove( child );
			session.remove( child );
		} );
		scope.inTransaction( session -> {
			ParentEntityA parent = session.find( ParentEntityA.class, "id" );
			assertThat( parent.getChildren() ).isEmpty();
		} );
	}

	@Entity(name = "ParentEntityA")
	@Table(name = "MAPSID_PARENT")
	public static class ParentEntityA {
		@Id
		@Column(name = "ID", nullable = false)
		String id;

		@OneToMany(mappedBy = "parent", cascade = ALL)
		Set<ChildEntityA> children = new HashSet<>();

		public ParentEntityA() {
		}

		public ParentEntityA(String id) {
			this.id = id;
		}

		public void addChild(ChildEntityA child) {
			children.add( child );
		}

		public Set<ChildEntityA> getChildren() {
			return children;
		}

		public String getId() {
			return id;
		}
	}

	@Entity(name = "ChildEntityA")
	@Table(name = "MAPSID_CHILD")
	public static class ChildEntityA {
		@EmbeddedId
		ChildId childId;

		@ManyToOne
		@MapsId("parentId")
		@JoinColumn(name = "PARENT_ID", referencedColumnName = "ID")
		ParentEntityA parent;

		@Column(name = "FLAG")
		boolean flag;

		public ChildEntityA() {
		}

		public ChildEntityA(ParentEntityA parent) {
			this.parent = parent;
			this.childId = new ChildId( parent.getId() );
		}

		public boolean isFlag() {
			return flag;
		}

		public void setFlag(boolean flag) {
			this.flag = flag;
		}
	}

	@Embeddable
	public static class ChildId {
		@Column(name = "PARENT_ID", nullable = false)
		String parentId;

		public ChildId() {
		}

		public ChildId(String parentId) {
			this.parentId = parentId;
		}
	}

	@Entity(name = "ParentEntityB")
	@Table(name = "MAPSID_PARENT")
	public static class ParentEntityB {
		@Id
		@Column(name = "ID", nullable = false)
		String id;

		@OneToMany(mappedBy = "parent")
		Set<ChildEntityB> children = new HashSet<>();
	}

	@Entity(name = "ChildEntityB")
	@Table(name = "MAPSID_CHILD")
	public static class ChildEntityB {
		@EmbeddedId
		ChildId childId;

		@ManyToOne
		@MapsId("parentId")
		@JoinColumn(name = "PARENT_ID", referencedColumnName = "ID")
		ParentEntityB parent;
	}
}
