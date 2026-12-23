package org.hibernate.orm.test.refresh;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		RefreshAcrossCollectionTest.JoinOwner.class, RefreshAcrossCollectionTest.SelectOwner.class,
		RefreshAcrossCollectionTest.Middle.class, RefreshAcrossCollectionTest.Leaf.class
})
@SessionFactory
@JiraKey("HHH-21044")
class RefreshAcrossCollectionTest {
	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var middle = new Middle();
			middle.id = 1;
			session.persist( middle );
			var leaf = new Leaf();
			leaf.id = 1;
			leaf.label = "stored";
			leaf.middle = middle;
			session.persist( leaf );
			var joinOwner = new JoinOwner();
			joinOwner.id = 1;
			joinOwner.middle = middle;
			session.persist( joinOwner );
			var selectOwner = new SelectOwner();
			selectOwner.id = 1;
			selectOwner.middle = middle;
			session.persist( selectOwner );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void refreshAcrossNonCascadingJoinPreservesPendingChange(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var leaf = session.find( Leaf.class, 1 );
			var owner = session.getReference( JoinOwner.class, 1 );
			leaf.label = "pending";
			session.refresh( owner );
		} );
		scope.inTransaction( session ->
				assertEquals( "pending", session.find( Leaf.class, 1 ).label ) );
	}

	@Test
	void refreshAcrossNonCascadingSelectPreservesPendingChange(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var leaf = session.find( Leaf.class, 1 );
			var owner = session.getReference( SelectOwner.class, 1 );
			leaf.label = "pending";
			session.refresh( owner );
		} );
		scope.inTransaction( session ->
				assertEquals( "pending", session.find( Leaf.class, 1 ).label ) );
	}

	@Test
	void refreshStillCascadesToCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var leaf = session.find( Leaf.class, 1 );
			var middle = session.getReference( Middle.class, 1 );
			leaf.label = "pending";
			session.refresh( middle );
		} );
		scope.inTransaction( session ->
				assertEquals( "stored", session.find( Leaf.class, 1 ).label ) );
	}

	@Entity(name = "CollectionJoinOwner")
	static class JoinOwner {
		@Id int id;
		@ManyToOne @Fetch(FetchMode.JOIN) Middle middle;
	}

	@Entity(name = "CollectionSelectOwner")
	static class SelectOwner {
		@Id int id;
		@ManyToOne @Fetch(FetchMode.SELECT) Middle middle;
	}

	@Entity(name = "CollectionMiddle")
	static class Middle {
		@Id int id;
		@OneToMany(mappedBy = "middle", fetch = FetchType.EAGER, cascade = CascadeType.REFRESH)
		@Fetch(FetchMode.SELECT)
		Set<Leaf> leaves = new HashSet<>();
	}

	@Entity(name = "CollectionLeaf")
	static class Leaf {
		@Id int id;
		String label;
		@ManyToOne(fetch = FetchType.LAZY) Middle middle;
	}
}
