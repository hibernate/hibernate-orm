package org.hibernate.orm.test.metamodel.representation.resolver;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.mapping.Component;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

/**
 * A nested embeddable of an identifier copied by {@code @MapsId} keeps its declaration in the copy.
 */
@JiraKey("HHH-20967")
@DomainModel(annotatedClasses = {
		MapsIdRepresentationResolverTests.Parent.class,
		MapsIdRepresentationResolverTests.Child.class
})
public class MapsIdRepresentationResolverTests {
	@Test
	public void nestedIdentifierKeepsItsDeclarationInTheParent(DomainModelScope scope) {
		assertThat( key( (Component) scope.getEntityBinding( Parent.class ).getIdentifier() ).getRepresentationResolver(),
				equalTo( RecordingResolver.Closer.class ) );
	}

	@Test
	public void nestedIdentifierKeepsItsDeclarationInTheMapsIdCopy(DomainModelScope scope) {
		final var childId = (Component) scope.getEntityBinding( Child.class ).getIdentifier();
		final var parentId = (Component) childId.getProperty( "parent" ).getValue();
		assertThat( key( parentId ).getRepresentationResolver(), equalTo( RecordingResolver.Closer.class ) );
	}

	private static Component key(Component parentId) {
		return (Component) parentId.getProperty( "key" ).getValue();
	}

	@Embeddable
	@ManagedTypeRepresentationResolver(RecordingResolver.Closer.class)
	public static class NestedKey {
		String code;
	}

	@Embeddable
	public static class ParentId {
		NestedKey key;
	}

	@Entity(name = "MapsIdParent")
	public static class Parent {
		@EmbeddedId
		ParentId id;
	}

	@Embeddable
	public static class ChildId {
		ParentId parent;
		Integer seq;
	}

	@Entity(name = "MapsIdChild")
	public static class Child {
		@EmbeddedId
		ChildId id;
		@MapsId("parent")
		@ManyToOne
		Parent parent;
	}
}
