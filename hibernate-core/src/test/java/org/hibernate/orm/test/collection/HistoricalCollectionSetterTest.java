package org.hibernate.orm.test.collection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		HistoricalCollectionSetterTest.SizingParent.class,
		HistoricalCollectionSetterTest.Bar.class,
		HistoricalCollectionSetterTest.CopyingParent.class,
		HistoricalCollectionSetterTest.ReadingParent.class,
		HistoricalCollectionSetterTest.Child.class
})
@SessionFactory
class HistoricalCollectionSetterTest {
	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-3951")
	void eagerSetSizeInSetter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new SizingParent();
			parent.id = 1;
			for ( int id = 1; id <= 3; id++ ) {
				var bar = new Bar();
				bar.id = id;
				parent.bars.add( bar );
			}
			session.persist( parent );
		} );
		scope.inTransaction( session -> {
			var parent = session.find( SizingParent.class, 1 );
			System.out.println( "HHH-3951: final size=" + parent.bars.size() + ", setter size=" + parent.capacity );
			assertEquals( 3, parent.bars.size(), "Final collection contents" );
			assertEquals( 3, parent.capacity, "Collection contents visible inside setter" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void copyingElementCollectionInSetter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new CopyingParent();
			parent.id = 1;
			var child = new Child();
			child.name = "child";
			parent.children.add( child );
			session.persist( parent );
			session.flush();
			session.clear();
			var found = session.find( CopyingParent.class, 1 );
			System.out.println( "HHH-14399 copy: final size=" + found.children.size() );
			assertEquals( 1, found.children.size(), "Copied collection contents" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void readingElementCollectionInSetter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new ReadingParent();
			parent.id = 1;
			var child = new Child();
			child.name = "child";
			parent.children.add( child );
			session.persist( parent );
			session.flush();
			session.clear();
			var found = session.find( ReadingParent.class, 1 );
			System.out.println( "HHH-14399 read: final size=" + found.children.size() + ", setter size=" + found.seen );
			assertEquals( 1, found.children.size(), "Final collection contents" );
			assertEquals( 1, found.seen, "Collection contents visible inside setter" );
		} );
	}

	@Entity(name = "SizingParent")
	static class SizingParent {
		int id;
		Set<Bar> bars = new HashSet<>();
		int capacity;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@OneToMany(fetch = FetchType.EAGER, cascade = CascadeType.ALL)
		public Set<Bar> getBars() {
			return bars;
		}

		public void setBars(Set<Bar> bars) {
			this.bars = bars;
			if ( bars != null ) {
				capacity = bars.size();
			}
		}
	}

	@Entity(name = "Bar")
	static class Bar {
		@Id
		int id;
	}

	@Entity(name = "CopyingParent")
	static class CopyingParent {
		int id;
		List<Child> children = new ArrayList<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		public List<Child> getChildren() {
			return children;
		}

		public void setChildren(List<Child> children) {
			this.children = new ArrayList<>( children );
		}
	}

	@Entity(name = "ReadingParent")
	static class ReadingParent {
		int id;
		List<Child> children = new ArrayList<>();
		int seen;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@ElementCollection(fetch = FetchType.EAGER)
		@OrderColumn
		public List<Child> getChildren() {
			return children;
		}

		public void setChildren(List<Child> children) {
			this.children = children;
			seen = children.size();
		}
	}

	@Embeddable
	static class Child {
		String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}
}
