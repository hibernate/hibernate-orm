package org.hibernate.temporal.audit.inheritance;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;

@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditEmbeddableExclusionTest.Document.class,
		AuditEmbeddableExclusionTest.Details.class,
		AuditEmbeddableExclusionTest.ExtendedDetails.class
})
@ServiceRegistry(settings = @Setting(
		name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.TemporalInsertUpdateOrderingTest$Changesets"
))
class AuditEmbeddableExclusionTest {
	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var document = new Document();
			document.id = 1;
			document.details = new ExtendedDetails();
			document.details.label = "abc";
			document.details.note = "first";
			session.persist( document );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void updateOnlyExcluded(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Document.class, 1 ).details.note = "other" );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertThat( log.getHistory( Document.class, 1 ) )
					.singleElement().satisfies( entry -> {
						assertThat( entry.entity().details ).isInstanceOf( ExtendedDetails.class );
						assertThat( entry.entity().details.note ).isNull();
					} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void changeSubtypeAndExcludedValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var doc = session.find( Document.class, 1 );
			doc.details = new Details();
			doc.details.label = "abc";
			doc.details.note = "other";
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var history = log.getHistory( Document.class, 1 );
			assertThat( history ).hasSize( 2 );
			assertThat( history.get( 0 ).entity().details ).isExactlyInstanceOf( ExtendedDetails.class );
			assertThat( history.get( 1 ).entity().details ).isExactlyInstanceOf( Details.class );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void discriminatorAloneLeavesEmbeddableNull(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Document.class, 1 ).details.label = null );
		scope.inTransaction( session -> {
			final var details = new Details();
			details.note = "other";
			session.find( Document.class, 1 ).details = details;
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var history = log.getHistory( Document.class, 1 );
			assertThat( history ).hasSize( 3 );
			assertThat( history.get( 0 ).entity().details ).isExactlyInstanceOf( ExtendedDetails.class );
			assertThat( history.get( 1 ).entity().details ).isNull();
			assertThat( history.get( 2 ).entity().details ).isNull();
		}
	}

	@Entity(name = "Document")
	@Audited
	static class Document {
		@Id
		int id;
		@Embedded
		Details details;
	}

	@Embeddable
	@DiscriminatorColumn(name = "details_kind")
	@DiscriminatorValue("basic")
	static class Details {
		String label;
		@Audited.Excluded
		String note;
	}

	@Embeddable
	@DiscriminatorValue("more")
	static class ExtendedDetails extends Details {
		String extra;
	}
}
