package org.hibernate.orm.test.annotations.derivedidentities;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@JiraKey("HHH-7135")
@DomainModel(annotatedClasses = {
		CompositeDerivedIdentityJoinedInheritanceTest.Owner.class,
		CompositeDerivedIdentityJoinedInheritanceTest.Parent.class,
		CompositeDerivedIdentityJoinedInheritanceTest.Child.class
})
@SessionFactory
class CompositeDerivedIdentityJoinedInheritanceTest {
	@Test
	void persistCompositeDerivedIdentity(SessionFactoryScope scope) {
		final var id = new OwnerId( 11, 12 );
		scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = id;
			session.persist( owner );
			final var child = new Child();
			child.owner = owner;
			child.description = "child";
			session.persist( child );
		} );
		scope.inTransaction( session -> {
			final var child = session.createQuery( "from CompositeDerivedChild", Child.class ).getSingleResult();
			assertEquals( id, child.owner.id );
			assertEquals( "child", child.description );
		} );
	}

	@Embeddable
	public record OwnerId(@Column(name = "owner_number") Integer number,
			@Column(name = "owner_branch") Integer branch) {
	}

	@Entity(name = "CompositeDerivedOwner")
	public static class Owner {
		@EmbeddedId
		OwnerId id;
	}

	@Entity(name = "CompositeDerivedParent")
	@Inheritance(strategy = InheritanceType.JOINED)
	public abstract static class Parent {
		@Id
		@OneToOne
		@JoinColumns({
				@JoinColumn(name = "parent_number", referencedColumnName = "owner_number"),
				@JoinColumn(name = "parent_branch", referencedColumnName = "owner_branch")
		})
		Owner owner;
	}

	@Entity(name = "CompositeDerivedChild")
	@PrimaryKeyJoinColumns({
			@PrimaryKeyJoinColumn(name = "child_number", referencedColumnName = "parent_number"),
			@PrimaryKeyJoinColumn(name = "child_branch", referencedColumnName = "parent_branch")
	})
	public static class Child extends Parent {
		String description;
	}
}
