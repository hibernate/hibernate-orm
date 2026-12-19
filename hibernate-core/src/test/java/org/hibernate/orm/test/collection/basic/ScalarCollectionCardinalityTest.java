package org.hibernate.orm.test.collection.basic;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OrderColumn;

import org.hibernate.Hibernate;
import org.hibernate.annotations.ListIndexBase;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = OwnerWithValues.class)
@SessionFactory
@JiraKey("HHH-21223")
class ScalarCollectionCardinalityTest {
	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void updateAndDeleteByListIndex(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new OwnerWithValues();
			owner.words.addAll( List.of( "one", "two", "three" ) );
			session.persist( owner );
		} );
		scope.inTransaction( session -> {
			final var words = session.find( OwnerWithValues.class, 1 ).words;
			assertEquals( 3, Hibernate.size( words ) );
			assertEquals( "two", Hibernate.get( words, 1 ) );
			words.remove( 0 );
		} );
		scope.inTransaction( session -> {
			final var words = session.find( OwnerWithValues.class, 1 ).words;
			assertEquals( 2, Hibernate.size( words ) );
			assertEquals( List.of( "two", "three" ), words );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21500")
	void negativeIndexBase(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new OwnerWithValues();
			owner.labels.addAll( List.of( "a", "b" ) );
			session.persist( owner );
		} );
		scope.inSession( session -> {
			final var labels = session.find( OwnerWithValues.class, 1 ).labels;
			assertEquals( 2, Hibernate.size( labels ) );
			final var persister = scope.getSessionFactory().getMappingMetamodel()
					.getCollectionDescriptor( OwnerWithValues.class.getName() + ".labels" );
			assertTrue( persister.indexExists( 1, 1, session ) );
			assertFalse( persister.indexExists( 1, 2, session ) );
			assertEquals( "a", Hibernate.get( labels, 0 ) );
			assertFalse( Hibernate.isInitialized( labels ) );
			assertEquals( List.of( "a", "b" ), labels );
		} );
	}

	@Test
	void uninitializedCollectionSizes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new OwnerWithValues();
			var pair = new Pair();
			pair.secondValue = "present";
			owner.pairs.add( pair );
			session.persist( owner );
		} );
		scope.inSession( session -> {
			var owner = session.find( OwnerWithValues.class, 1 );
			assertEquals( 0, Hibernate.size( owner.words ) );
			assertEquals( 1, Hibernate.size( owner.pairs ) );
			assertFalse( Hibernate.isInitialized( owner.words ) );
			assertFalse( Hibernate.isInitialized( owner.pairs ) );
		} );
	}
}

@Entity
class OwnerWithValues {
	@Id int id = 1;
	@ElementCollection Set<Pair> pairs = new HashSet<>();
	@ElementCollection @OrderColumn @ListIndexBase(5) List<String> words = new ArrayList<>();
	@ElementCollection @OrderColumn @ListIndexBase(-1) List<String> labels = new ArrayList<>();
}

@Embeddable
class Pair {
	String firstValue;
	String secondValue;
}
