package org.hibernate.orm.test.collection;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.cfg.StatisticsSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

@DomainModel(annotatedClasses = {
		LazyCollectionSetterLoadingTest.ReadingOwner.class,
		LazyCollectionSetterLoadingTest.CopyingOwner.class,
		LazyCollectionSetterLoadingTest.ValueChild.class,
		LazyCollectionSetterLoadingTest.CyclicOwner.class,
		LazyCollectionSetterLoadingTest.CyclicChild.class
})
@ServiceRegistry(settings = @Setting(name = StatisticsSettings.GENERATE_STATISTICS, value = "true"))
@SessionFactory
class LazyCollectionSetterLoadingTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var reading = new ReadingOwner();
			reading.id = 1;
			var copying = new CopyingOwner();
			copying.id = 1;
			var cyclic = new CyclicOwner();
			cyclic.id = 1;
			cyclic.zLabel = "loaded";
			for ( int id = 1; id <= 3; id++ ) {
				var readValue = new ValueChild();
				readValue.name = "child " + id;
				reading.children.add( readValue );
				var copyValue = new ValueChild();
				copyValue.name = "child " + id;
				copying.children.add( copyValue );
				var cyclicChild = new CyclicChild();
				cyclicChild.id = id;
				cyclicChild.parent = cyclic;
				cyclic.children.add( cyclicChild );
			}
			session.persist( reading );
			session.persist( copying );
			session.persist( cyclic );
		} );
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void readLazyElementCollectionInSetter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( ReadingOwner.class, 1 );
			System.out.println(
					"LAZY read: setter=" + owner.seen + ", final=" + owner.children.size()
							+ ", SQL=" + scope.getSessionFactory().getStatistics().getPrepareStatementCount()
			);
			assertEquals( 3, owner.children.size() );
			assertEquals( 3, owner.seen );
			assertEquals( 2, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void copyLazyElementCollectionInSetter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( CopyingOwner.class, 1 );
			System.out.println(
					"LAZY copy: final=" + owner.children.size()
							+ ", SQL=" + scope.getSessionFactory().getStatistics().getPrepareStatementCount()
			);
			assertEquals(
					List.of( "child 1", "child 2", "child 3" ),
					owner.children.stream().map( child -> child.name ).toList()
			);
			assertEquals( 2, scope.getSessionFactory().getStatistics().getPrepareStatementCount() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void readJoinFetchedLazyElementCollectionInSetter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.createSelectionQuery(
					"from LazyReadingOwner o join fetch o.children",
					ReadingOwner.class
			).getSingleResult();
			System.out.println(
					"LAZY join fetch: setter=" + owner.seen + ", final=" + owner.children.size()
							+ ", SQL=" + scope.getSessionFactory().getStatistics().getPrepareStatementCount()
			);
			assertEquals( 3, owner.children.size() );
			assertEquals( 3, owner.seen, "Collection contents visible inside setter" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void recursiveLoadFromLazyCollectionSetter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = session.find( CyclicOwner.class, 1 );
			var seenByChildren = owner.children.stream().map( child -> child.parentSizeSeen ).toList();
			var labelsSeenByChildren = owner.children.stream().map( child -> child.parentLabelSeen ).toList();
			System.out.println(
					"LAZY cycle: parent setter=" + owner.seen + ", final=" + owner.children.size()
							+ ", child setters=" + seenByChildren + ", child labels=" + labelsSeenByChildren
							+ ", final label=" + owner.zLabel
							+ ", parent setter calls=" + owner.setterCalls + ", setter results=" + owner.setterResults
							+ ", SQL=" + scope.getSessionFactory().getStatistics().getPrepareStatementCount()
			);
			assertEquals( 3, owner.children.size() );
			assertEquals( 3, owner.seen );
			assertEquals( "loaded", owner.zLabel );
			for ( var child : owner.children ) {
				assertSame( owner, child.parent );
			}
			assertEquals( 1, owner.setterCalls );
			assertEquals( List.of( 3 ), owner.setterResults );
		} );
	}

	@Entity(name = "LazyReadingOwner")
	static class ReadingOwner {
		int id;
		List<ValueChild> children = new ArrayList<>();
		int seen;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.LAZY)
		@OrderColumn
		public List<ValueChild> getChildren() {
			return children;
		}

		public void setChildren(List<ValueChild> children) {
			this.children = children;
			seen = children.size();
		}
	}

	@Entity(name = "LazyCopyingOwner")
	static class CopyingOwner {
		int id;
		List<ValueChild> children = new ArrayList<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.LAZY)
		@OrderColumn
		public List<ValueChild> getChildren() {
			return children;
		}

		public void setChildren(List<ValueChild> children) {
			this.children = new ArrayList<>( children );
		}
	}

	@Embeddable
	static class ValueChild {
		String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "LazyCyclicOwner")
	static class CyclicOwner {
		int id;
		List<CyclicChild> children = new ArrayList<>();
		int seen;
		int setterCalls;
		List<Integer> setterResults = new ArrayList<>();
		String zLabel;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@OneToMany(mappedBy = "parent", fetch = FetchType.LAZY, cascade = CascadeType.ALL)
		@OrderColumn
		public List<CyclicChild> getChildren() {
			return children;
		}

		public void setChildren(List<CyclicChild> children) {
			setterCalls++;
			this.children = children;
			seen = children.size();
			setterResults.add( seen );
		}

		public String getZLabel() {
			return zLabel;
		}

		public void setZLabel(String zLabel) {
			this.zLabel = zLabel;
		}
	}

	@Entity(name = "LazyCyclicChild")
	static class CyclicChild {
		int id;
		CyclicOwner parent;
		int parentSizeSeen;
		String parentLabelSeen;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ManyToOne(fetch = FetchType.LAZY)
		public CyclicOwner getParent() {
			return parent;
		}

		public void setParent(CyclicOwner parent) {
			this.parent = parent;
			if ( parent != null ) {
				parentSizeSeen = parent.getChildren().size();
				parentLabelSeen = parent.getZLabel();
			}
		}
	}
}
