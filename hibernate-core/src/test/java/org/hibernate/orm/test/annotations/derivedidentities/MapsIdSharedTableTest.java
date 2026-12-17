package org.hibernate.orm.test.annotations.derivedidentities;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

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

import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.CascadeType.ALL;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two entities with a {@code @MapsId} {@code @EmbeddedId} are mapped to the same table, so the
 * {@code @MapsId} column is also the join column of another {@code @ManyToOne}. Updating or
 * deleting one of them must still restrict on every primary key column.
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
			ParentEntityA a = new ParentEntityA( "A" );
			a.addChild( new ChildEntityA( a, 1 ) );
			a.addChild( new ChildEntityA( a, 2 ) );
			ParentEntityA b = new ParentEntityA( "B" );
			b.addChild( new ChildEntityA( b, 1 ) );
			session.persist( a );
			session.persist( b );
		} );
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void updateChild(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			ParentEntityA parent = session.find( ParentEntityA.class, "A" );
			parent.getChild( 1 ).setFlag( true );
		} );
		assertThat( children( scope ) )
				.containsExactly( Map.entry( "A:1", true ), Map.entry( "A:2", false ), Map.entry( "B:1", false ) );
	}

	@Test
	void deleteChild(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			ParentEntityA parent = session.find( ParentEntityA.class, "A" );
			ChildEntityA child = parent.getChild( 1 );
			parent.getChildren().remove( child );
			session.remove( child );
		} );
		assertThat( children( scope ).keySet() ).containsExactly( "A:2", "B:1" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20382")
	void reversedSourceOrderRetainsAllKeyRestrictions(SessionFactoryScope scope) {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" )
				.applySetting(
						AvailableSettings.FLUSH_QUEUE_TYPE,
						scope.getSessionFactory().getProperties().getOrDefault( AvailableSettings.FLUSH_QUEUE_TYPE, "graph" )
				)
				.build();
				var factory = SessionFactoryUtil.buildSessionFactory(
						MetadataBuildingTestHelper.buildMetadata(
								registry,
								ParentEntityA.class,
								ChildEntityA.class,
								ChildEntityB.class,
								ParentEntityB.class
						)
				) ) {
			factory.inTransaction( session -> session.find( ParentEntityA.class, "A" ).getChild( 1 ).setFlag( true ) );
			assertThat( children( scope ) )
					.containsExactly( Map.entry( "A:1", true ), Map.entry( "A:2", false ), Map.entry( "B:1", false ) );
			factory.inTransaction( session -> {
				final var parent = session.find( ParentEntityA.class, "A" );
				final var child = parent.getChild( 1 );
				parent.getChildren().remove( child );
				session.remove( child );
			} );
			assertThat( children( scope ).keySet() ).containsExactly( "A:2", "B:1" );
		}
	}

	private static Map<String, Boolean> children(SessionFactoryScope scope) {
		return scope.fromTransaction( session ->
				session.createSelectionQuery( "from ChildEntityA", ChildEntityA.class )
						.getResultList()
						.stream()
						.collect( toMap( ChildEntityA::key, ChildEntityA::isFlag, (x, y) -> x, TreeMap::new ) ) );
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

		public ChildEntityA getChild(int childNo) {
			return children.stream()
					.filter( child -> child.childId.childNo == childNo )
					.findFirst()
					.orElseThrow();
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

		public ChildEntityA(ParentEntityA parent, int childNo) {
			this.parent = parent;
			this.childId = new ChildId( parent.getId(), childNo );
		}

		public String key() {
			return childId.parentId + ":" + childId.childNo;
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

		@Column(name = "CHILD_NO", nullable = false)
		int childNo;

		public ChildId() {
		}

		public ChildId(String parentId, int childNo) {
			this.parentId = parentId;
			this.childNo = childNo;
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
