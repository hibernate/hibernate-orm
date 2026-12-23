package org.hibernate.temporal.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SecondaryTable;
import jakarta.validation.constraints.NotNull;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.cfg.SchemaToolingSettings;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.cfg.ValidationSettings;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@SessionFactory
@DomainModel(annotatedClasses = {
		AuditAuxiliaryTableBeanValidationDDLTest.Parent.class,
		AuditAuxiliaryTableBeanValidationDDLTest.AuditedEntity.class
})
@ServiceRegistry(settings = {
		@Setting(name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
				value = "org.hibernate.temporal.audit.AuditAuxiliaryTableBeanValidationDDLTest$TxIdSupplier"),
		@Setting(name = ValidationSettings.JAKARTA_VALIDATION_MODE, value = "DDL"),
		@Setting(name = SchemaToolingSettings.APPLY_VALIDATION_CONSTRAINTS, value = "")
})
class AuditAuxiliaryTableBeanValidationDDLTest {
	@Test
	void beanValidationNotNullPropagatesToAuditTables(SessionFactoryScope scope) {
		scope.getSessionFactory();

		final PersistentClass entityBinding =
				scope.getMetadataImplementor().getEntityBinding( AuditedEntity.class.getName() );

		assertAuxiliaryColumnIsNotNull( entityBinding, entityBinding.getAuxiliaryTable(), "status" );
		assertAuxiliaryColumnIsNotNull( entityBinding, entityBinding.getAuxiliaryTable(), "parent" );
		assertAuxiliaryColumnIsNotNull( entityBinding, secondaryAuditTable( entityBinding, "secondaryStatus" ),
				"secondaryStatus" );
		assertAuxiliaryColumnIsNotNull( entityBinding, secondaryAuditTable( entityBinding, "secondaryParent" ),
				"secondaryParent" );
		assertAuxiliaryColumnIsAbsent( entityBinding, entityBinding.getAuxiliaryTable(), "excluded" );
	}

	@Test
	@JiraKey("HHH-21531")
	void columnsRecordingAnAbsentRowRemainNullable(SessionFactoryScope scope) {
		scope.getSessionFactory();

		final PersistentClass entityBinding =
				scope.getMetadataImplementor().getEntityBinding( AuditedEntity.class.getName() );

		assertAuxiliaryColumnIsNullable( entityBinding, secondaryAuditTable( entityBinding, "joinedParent" ),
				"joinedParent" );
		assertAuxiliaryColumnIsNullable( entityBinding, secondaryAuditTable( entityBinding, "mandatoryIfPresent" ),
				"mandatoryIfPresent" );
	}

	@Test
	@JiraKey("HHH-21531")
	void explicitNotNullConstraintPropagatesFromColumnMappedNotNull(SessionFactoryScope scope) {
		scope.getSessionFactory();

		final PersistentClass entityBinding =
				scope.getMetadataImplementor().getEntityBinding( AuditedEntity.class.getName() );

		assertAuxiliaryColumnIsNotNull( entityBinding, secondaryAuditTable( entityBinding, "requiredJoinedParent" ),
				"requiredJoinedParent" );
		assertAuxiliaryColumnIsNotNull( entityBinding, secondaryAuditTable( entityBinding, "alwaysMandatory" ),
				"alwaysMandatory" );
	}

	@Test
	@JiraKey("HHH-21531")
	void explicitNotNullConstraintPropagatesFromSharedColumn(SessionFactoryScope scope) {
		scope.getSessionFactory();

		final PersistentClass entityBinding =
				scope.getMetadataImplementor().getEntityBinding( AuditedEntity.class.getName() );

		assertAuxiliaryColumnIsNotNull( entityBinding, secondaryAuditTable( entityBinding, "sharedParent" ),
				"sharedParent" );
	}

	private static Table secondaryAuditTable(PersistentClass entityBinding, String propertyName) {
		final var sourceColumn = entityBinding.getProperty( propertyName ).getColumns().get( 0 );
		for ( var join : entityBinding.getJoins() ) {
			if ( join.getTable().getColumn( sourceColumn ) != null ) {
				return join.getAuxiliaryTable();
			}
		}
		throw new AssertionError( "No secondary audit table found for property " + propertyName );
	}

	private static void assertAuxiliaryColumnIsNotNull(
			PersistentClass entityBinding,
			Table auxiliaryTable,
			String propertyName) {
		final var sourceColumn = entityBinding.getProperty( propertyName ).getColumns().get( 0 );
		final var auxiliaryColumn = auxiliaryTable.getColumn( sourceColumn );

		assertThat( sourceColumn.isNullable() ).isFalse();
		assertThat( auxiliaryColumn ).isNotNull();
		assertThat( auxiliaryColumn.isNullable() ).isFalse();
	}

	private static void assertAuxiliaryColumnIsNullable(
			PersistentClass entityBinding,
			Table auxiliaryTable,
			String propertyName) {
		final var sourceColumn = entityBinding.getProperty( propertyName ).getColumns().get( 0 );
		final var auxiliaryColumn = auxiliaryTable.getColumn( sourceColumn );

		assertThat( sourceColumn.isNullable() ).isFalse();
		assertThat( auxiliaryColumn ).isNotNull();
		assertThat( auxiliaryColumn.isNullable() ).isTrue();
	}

	private static void assertAuxiliaryColumnIsAbsent(
			PersistentClass entityBinding,
			Table auxiliaryTable,
			String propertyName) {
		final var sourceColumn = entityBinding.getProperty( propertyName ).getColumns().get( 0 );

		assertThat( sourceColumn.isNullable() ).isFalse();
		assertThat( auxiliaryTable.getColumn( sourceColumn ) ).isNull();
	}

	public static class TxIdSupplier implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return 1;
		}
	}

	enum Status {
		ACTIVE,
		INACTIVE
	}

	@Audited
	@Entity(name = "AuditValidationParent")
	static class Parent {
		@Id
		Long id;
	}

	@Audited
	@Entity(name = "AuditValidationEntity")
	@SecondaryTable(name = "audit_validation_details")
	static class AuditedEntity {
		@Id
		Long id;

		@NotNull
		@Enumerated(EnumType.STRING)
		Status status;

		@NotNull
		@ManyToOne
		Parent parent;

		@NotNull
		@Column(table = "audit_validation_details")
		@Enumerated(EnumType.STRING)
		Status secondaryStatus;

		@NotNull
		@ManyToOne
		@JoinColumn(table = "audit_validation_details")
		Parent secondaryParent;

		@ManyToOne
		@JoinTable(name = "audit_validation_joined")
		Parent joinedParent;

		@Column(table = "audit_validation_details", nullable = false)
		String mandatoryIfPresent;

		@NotNull
		@ManyToOne
		@JoinTable(name = "audit_validation_required")
		Parent requiredJoinedParent;

		@NotNull
		@Column(table = "audit_validation_details", nullable = false)
		String alwaysMandatory;

		@NotNull
		@ManyToOne
		@JoinColumn(name = "shared_parent_id", table = "audit_validation_details", nullable = false)
		Parent sharedParent;

		@Column(name = "shared_parent_id", table = "audit_validation_details", nullable = false,
				insertable = false, updatable = false)
		Long sharedParentId;

		@Audited.Excluded
		@NotNull
		String excluded;
	}
}
