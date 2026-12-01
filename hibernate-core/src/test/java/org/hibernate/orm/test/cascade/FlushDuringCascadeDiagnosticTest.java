package org.hibernate.orm.test.cascade;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;

import org.hibernate.HibernateException;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PersistContext;
import org.hibernate.event.spi.PersistEvent;
import org.hibernate.event.spi.PersistEventListener;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = {
		FlushDuringCascadeDiagnosticTest.Parent.class,
		FlushDuringCascadeDiagnosticTest.Child.class
})
@SessionFactory
@JiraKey("HHH-4039")
class FlushDuringCascadeDiagnosticTest {
	@Test
	void identifiesAssociationWhenListenerFlushes(SessionFactoryScope scope) {
		scope.getSessionFactory().getServiceRegistry().getService( EventListenerRegistry.class )
				.prependListeners( EventType.PERSIST, new FlushOnChildPersist() );
		scope.inSession( session -> {
			final var parent = new Parent();
			final var child = new Child();
			parent.children.add( child );
			session.beginTransaction();
			try {
				final var exception = assertThrows( HibernateException.class, () -> session.persist( parent ) );
				assertThat( exception ).hasMessage( "Cannot flush the Session while a cascade operation is in progress" );
				assertThat( exception.getSuppressed() ).singleElement().satisfies(
						diagnostic -> assertThat( diagnostic ).hasMessage(
								"Cascade processing failed at '" + Parent.class.getName() + ".children'" )
				);
			}
			finally {
				session.getTransaction().rollback();
			}
		} );
	}

	@Entity(name = "CascadeDiagnosticParent")
	static class Parent {
		@Id long id = 1;
		@OneToMany(cascade = CascadeType.PERSIST)
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "CascadeDiagnosticChild")
	static class Child {
		@Id long id = 1;
	}

	static class FlushOnChildPersist implements PersistEventListener {
		@Override
		public void onPersist(PersistEvent event) {
		}

		@Override
		public void onPersist(PersistEvent event, PersistContext context) {
			if ( event.getObject() instanceof Child ) {
				event.getSession().flush();
			}
		}
	}
}
