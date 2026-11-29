package org.hibernate.orm.test.bytecode.enhancement.dirty;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.testing.bytecode.enhancement.EnhancerTestUtils.checkDirtyTracking;
import static org.hibernate.testing.bytecode.enhancement.EnhancerTestUtils.clearDirtyTracking;

/**
 * A change to a field which an embeddable subclass inherits from
 * its embeddable superclass must be tracked by its owner.
 */
@JiraKey("HHH-21307")
@DomainModel(annotatedClasses = {
		DirtyTrackingEmbeddableInheritanceTest.Event.class,
		DirtyTrackingEmbeddableInheritanceTest.BaseAudit.class,
		DirtyTrackingEmbeddableInheritanceTest.SubAudit.class
})
@SessionFactory
@BytecodeEnhanced
class DirtyTrackingEmbeddableInheritanceTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void inheritedField() {
		final Event event = new Event();
		final SubAudit audit = new SubAudit();
		event.audit = audit;
		clearDirtyTracking( event );
		audit.userName = "gavin";
		checkDirtyTracking( event, "audit" );
	}

	@Test
	void declaredField() {
		final Event event = new Event();
		final SubAudit audit = new SubAudit();
		event.audit = audit;
		clearDirtyTracking( event );
		audit.department = "sales";
		checkDirtyTracking( event, "audit" );
	}

	@Test
	void inheritedEmbeddedField() {
		final Holder holder = new Holder();
		final SubContactHolder contactHolder = new SubContactHolder();
		contactHolder.contact = new Contact();
		holder.contactHolder = contactHolder;
		clearDirtyTracking( holder );
		contactHolder.contact.email = "gavin@hibernate.org";
		checkDirtyTracking( holder, "contactHolder.contact" );
	}

	@Test
	void inheritedFieldWritten(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final Event event = new Event();
			final SubAudit audit = new SubAudit();
			audit.userName = "gavin";
			event.audit = audit;
			s.persist( event );
			s.flush();
			audit.userName = "steve";
		} );
		scope.inTransaction( s -> {
			final Event event = s.find( Event.class, 1L );
			assertThat( event.audit.userName ).isEqualTo( "steve" );
			event.audit.userName = "max";
		} );
		scope.inTransaction( s -> {
			final Event event = s.find( Event.class, 1L );
			assertThat( event.audit.userName ).isEqualTo( "max" );
		} );
	}

	@Entity(name = "Event")
	static class Event {
		@Id
		Long id = 1L;
		@Embedded
		BaseAudit audit;
	}

	@Embeddable
	@DiscriminatorColumn(name = "audit_type")
	@DiscriminatorValue("base")
	static class BaseAudit {
		@Column(name = "user_name")
		String userName;
	}

	@Embeddable
	@DiscriminatorValue("sub")
	static class SubAudit extends BaseAudit {
		String department;
	}

	// enhanced, but not part of the domain model

	@Entity
	static class Holder {
		@Id
		Long id;
		@Embedded
		ContactHolder contactHolder;
	}

	@Embeddable
	static class ContactHolder {
		@Embedded
		Contact contact;
	}

	@Embeddable
	static class SubContactHolder extends ContactHolder {
		String department;
	}

	@Embeddable
	static class Contact {
		String email;
	}
}
