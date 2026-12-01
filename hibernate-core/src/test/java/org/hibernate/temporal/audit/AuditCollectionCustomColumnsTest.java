package org.hibernate.temporal.audit;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = AuditCollectionCustomColumnsTest.Owner.class)
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.AuditCollectionCustomColumnsTest$ChangesetIds"))
class AuditCollectionCustomColumnsTest {
	@Test
	void preservesCustomColumnNames(SessionFactoryScope scope) {
		for ( String attribute : new String[] { "defaults", "custom" } ) {
			final var collection = scope.getMetadataImplementor()
					.getCollectionBinding( Owner.class.getName() + "." + attribute );
			assertEquals( "TX_ID", collection.getAuxiliaryColumn( "changesetId" ).getName() );
			assertEquals( "MOD_TYPE", collection.getAuxiliaryColumn( "modificationType" ).getName() );
			final var invalidatingChangesetId = collection.getAuxiliaryColumn( "invalidatingChangesetId" );
			if ( scope.getSessionFactory().getSessionFactoryOptions().getAuditStrategy() == AuditStrategy.VALIDITY ) {
				assertNotNull( invalidatingChangesetId );
				assertEquals( "TX_END", invalidatingChangesetId.getName() );
			}
			else {
				assertNull( invalidatingChangesetId );
			}
		}
	}

	@Test
	void readsCollectionHistory(SessionFactoryScope scope) {
		final var first = scope.fromTransaction( session -> {
			final var owner = new Owner();
			owner.id = 1L;
			owner.defaults.add( "first" );
			owner.custom.add( "first" );
			session.persist( owner );
			return session.getCurrentChangesetIdentifier();
		} );
		final var second = scope.fromTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			owner.defaults.add( "second" );
			owner.custom.remove( "first" );
			owner.custom.add( "second" );
			return session.getCurrentChangesetIdentifier();
		} );
		try (var session = scope.getSessionFactory().withOptions().atChangeset( first ).openSession()) {
			final var owner = session.find( Owner.class, 1L );
			assertEquals( Set.of( "first" ), owner.defaults );
			assertEquals( Set.of( "first" ), owner.custom );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( second ).openSession()) {
			final var owner = session.find( Owner.class, 1L );
			assertEquals( Set.of( "first", "second" ), owner.defaults );
			assertEquals( Set.of( "second" ), owner.custom );
		}
	}

	@Entity(name = "CustomColumnOwner")
	@Audited
	@Audited.Table(changesetIdColumn = "TX_ID", modificationTypeColumn = "MOD_TYPE",
			invalidatingChangesetIdColumn = "TX_END")
	static class Owner {
		@Id
		Long id;
		@ElementCollection
		@CollectionTable(name = "custom_column_default_tags")
		Set<String> defaults = new HashSet<>();
		@ElementCollection
		@CollectionTable(name = "custom_column_custom_tags")
		@Audited.CollectionTable(name = "custom_column_custom_tags_log")
		Set<String> custom = new HashSet<>();
	}

	public static class ChangesetIds implements ChangesetIdentifierSupplier<Integer> {
		private int changeset;
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++changeset;
		}
	}
}
