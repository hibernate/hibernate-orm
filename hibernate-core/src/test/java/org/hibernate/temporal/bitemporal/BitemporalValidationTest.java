package org.hibernate.temporal.bitemporal;

import java.time.Instant;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;

import org.hibernate.AnnotationException;
import org.hibernate.mapping.Column;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;

/// Invalid mappings of a [bitemporal][Bitemporal] entity are rejected at
/// startup: a missing or repeated business field annotation, or a collection
/// which is stored in its own table.
/// These tests exercise bootstrap only; they open no sessions and create no data.
@ServiceRegistry(settings = @Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"))
@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
class BitemporalValidationTest {

	/// Reject an element collection whose separate table has no system history
	/// or business period identity for the bitemporal owner.
	@Test
	void elementCollection(ServiceRegistryScope scope) {
		assertRejected( scope, "ElementCollectionOwner.tags", ElementCollectionOwner.class );
	}

	/// Reject an owning many-to-many association because the rows of its join table
	/// would be shared by every business period of the owner.
	@Test
	void manyToMany(ServiceRegistryScope scope) {
		assertRejected( scope, "ManyToManyOwner.tags", ManyToManyOwner.class, Tag.class );
	}

	/// Reject a unidirectional one-to-many association using the default join
	/// table, whose rows cannot distinguish the owner's business periods.
	@Test
	void oneToManyWithJoinTable(ServiceRegistryScope scope) {
		assertRejected( scope, "JoinTableOwner.tags", JoinTableOwner.class, Tag.class );
	}

	/// Accept a unidirectional one-to-many association whose foreign key is
	/// stored in the target table. Build and close the SessionFactory to verify
	/// bootstrap succeeds; this test does not open a session or read a collection.
	@Test
	void oneToManyWithJoinColumn(ServiceRegistryScope scope) {
		SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), JoinColumnOwner.class, Tag.class ) )
				.close();
	}

	/// Reject an entity without the required business version field, and verify
	/// that the error identifies the entity and the missing annotation.
	@Test
	void missingBusinessVersion(ServiceRegistryScope scope) {
		assertRejected( scope, MissingBusinessVersion.class,
				"has no field annotated '@Bitemporal.Version'" );
	}

	/// Reject two fields marked as the business start: the binder must report
	/// the ambiguity and the entity instead of choosing one of the fields.
	@Test
	void repeatedEffective(ServiceRegistryScope scope) {
		assertRejected( scope, RepeatedEffective.class,
				"has more than one field annotated '@Bitemporal.Effective'" );
	}

	@Test
	void completedMappingsRetainSystemColumnsAndBusinessPrimaryKey(ServiceRegistryScope scope) {
		for ( int bootstrap = 0; bootstrap < 2; bootstrap++ ) {
			var metadata = MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), JoinColumnOwner.class, Tag.class );
			var root = metadata.getEntityBinding( JoinColumnOwner.class.getName() ).getRootClass();
			assertThat( root.getStateManagementType() ).isEqualTo( BitemporalStateManagement.class );
			assertThat( root.getTable().getColumns() ).extracting( Column::getName )
					.containsOnlyOnce( "effective", "superseded", "businessVersion" );
			assertThat( root.getTable().getPrimaryKey().getColumns() ).extracting( Column::getName )
					.containsExactlyInAnyOrder( "id", "effective", "businessVersion" );
		}
	}

	@Test
	void subclassCollectionsAreValidated(ServiceRegistryScope scope) {
		assertRejected( scope, "ChildOwner.notes", JoinColumnOwner.class, ChildOwner.class, Tag.class );
	}

	@Entity(name = "ChildOwner")
	static class ChildOwner extends JoinColumnOwner {
		@ElementCollection
		Set<String> notes;
	}

	private static void assertRejected(ServiceRegistryScope scope, String role, Class<?>... entityClasses) {
		assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), entityClasses ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessageContaining( role )
				.hasMessageContaining( "is stored in its own table" );
	}

	private static void assertRejected(ServiceRegistryScope scope, Class<?> entityClass, String message) {
		assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), entityClass ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessageContaining( entityClass.getName() )
				.hasMessageContaining( message );
	}

	@Entity(name = "MissingBusinessVersion")
	@Bitemporal
	static class MissingBusinessVersion {
		@Id
		Long id;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
	}

	@Entity(name = "RepeatedEffective")
	@Bitemporal
	static class RepeatedEffective {
		@Id
		Long id;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Effective
		Instant recordedFrom;
		@Bitemporal.Superseded
		Instant validTo;
	}

	@Entity(name = "Tag")
	static class Tag {
		@Id
		Long id;
	}

	@Entity(name = "ElementCollectionOwner")
	@Bitemporal
	static class ElementCollectionOwner {
		@Id
		Long id;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
		@ElementCollection
		Set<String> tags;
	}

	@Entity(name = "ManyToManyOwner")
	@Bitemporal
	static class ManyToManyOwner {
		@Id
		Long id;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
		@ManyToMany
		Set<Tag> tags;
	}

	@Entity(name = "JoinTableOwner")
	@Bitemporal
	static class JoinTableOwner {
		@Id
		Long id;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
		@OneToMany
		Set<Tag> tags;
	}

	@Entity(name = "JoinColumnOwner")
	@Bitemporal
	static class JoinColumnOwner {
		@Id
		Long id;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
		@OneToMany
		@JoinColumn(name = "owner_id")
		Set<Tag> tags;
	}
}
