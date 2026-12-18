package org.hibernate.orm.test.collection;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.testing.logger.Triggerable;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.logger.LoggerInspectionExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;

/**
 * Replacing a collection of a managed entity by a new collection instance must not log HHH000502
 * ("the property is immutable"): a collection has no column in the entity table, its changes are
 * applied by the collection actions. The real case of HHH000502 (a non-updatable singular attribute
 * mapped to columns) is covered by {@code OneToOneMapsIdChangeParentTest}.
 */
@JiraKey("HHH-21479")
@DomainModel(annotatedClasses = ReplacedCollectionImmutableWarningTest.Owner.class)
@SessionFactory
public class ReplacedCollectionImmutableWarningTest {

	@RegisterExtension
	public LoggerInspectionExtension logInspection =
			LoggerInspectionExtension.builder().setLogger( CORE_LOGGER ).build();

	private final Triggerable triggerable = logInspection.watchForLogMessages( "HHH000502:" );

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = new Owner();
			owner.id = 1L;
			owner.tags.add( "a" );
			owner.tags.add( "b" );
			session.persist( owner );
		} );
		triggerable.reset();
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testReplacedCollectionDoesNotLogImmutableWarning(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = session.find( Owner.class, 1L );
			final Set<String> tags = new HashSet<>( owner.tags );
			tags.remove( "b" );
			// the usual setter of an application: a new collection instance
			owner.tags = tags;
		} );

		assertThat( triggerable.wasTriggered() )
				.as( "HHH000502 logged for a replaced collection: " + triggerable.triggerMessages() )
				.isFalse();
		scope.inTransaction( session ->
				assertThat( session.find( Owner.class, 1L ).tags ).containsExactly( "a" ) );
	}

	@Entity(name = "Owner")
	public static class Owner {
		@Id
		Long id;

		@ElementCollection
		Set<String> tags = new HashSet<>();
	}
}
