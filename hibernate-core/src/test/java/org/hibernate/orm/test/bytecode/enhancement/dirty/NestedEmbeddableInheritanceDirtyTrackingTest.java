package org.hibernate.orm.test.bytecode.enhancement.dirty;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-14717")
@DomainModel(annotatedClasses = {
		NestedEmbeddableInheritanceDirtyTrackingTest.Base.class,
		NestedEmbeddableInheritanceDirtyTrackingTest.Child.class
})
@SessionFactory
@BytecodeEnhanced(runNotEnhancedAsWell = true)
class NestedEmbeddableInheritanceDirtyTrackingTest {
	@Test
	void updatesDeeplyNestedEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var child = new Child();
			child.id = 1L;
			child.details = new Details();
			child.details.middle = new Middle();
			child.details.middle.inner = new Inner();
			child.details.middle.inner.note = "before";
			session.persist( child );
		} );
		scope.inTransaction( session -> {
			final var child = session.find( Child.class, 1L );
			child.details.middle.inner.note = "after";
		} );
		scope.inTransaction( session -> {
			final var child = session.find( Child.class, 1L );
			assertThat( child.details.middle.inner.note ).isEqualTo( "after" );
		} );
	}

	@Entity(name = "Base")
	static class Base {
		@Id
		long id;
	}

	@Entity(name = "Child")
	static class Child extends Base {
		@Embedded
		Details details;
	}

	@Embeddable
	static class Details {
		@Embedded
		Middle middle;
	}

	@Embeddable
	static class Middle {
		@Embedded
		Inner inner;
	}

	@Embeddable
	static class Inner {
		String note;
	}
}
