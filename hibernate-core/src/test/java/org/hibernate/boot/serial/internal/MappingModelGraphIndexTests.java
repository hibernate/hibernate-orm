package org.hibernate.boot.serial.internal;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.hibernate.boot.mapping.internal.jpa.JpaStaticMetamodelInjectionSource;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.metamodel.internal.FactoryScopedJsonRequirement;
import org.hibernate.metamodel.internal.EncryptedAttributeDeclaration;
import org.hibernate.annotations.Encrypted;
import org.hibernate.boot.internal.EncryptionIntegrator;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.type.SqlTypes;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.ColumnNameLifecycle;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.mapping.AppliedMappingPart;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.metamodel.internal.AttributeUsageHandoff;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DomainModel(annotatedClasses = MappingModelGraphIndexTests.IndexedEntity.class)
class MappingModelGraphIndexTests {
	@Test
	void duplicateStableRoleIsRejected() {
		final var index = new LinkedHashMap<MappingRole, Object>();
		final MappingRole role = MappingRole.entity( "Book" ).appendAttribute( "title" );
		MappingModelGraphIndex.putUnique( index, role, new Object(), "basic value" );

		assertThatThrownBy( () -> MappingModelGraphIndex.putUnique(
				index,
				role,
				new Object(),
				"basic value"
		) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessageContaining( role.getFullPath() );
	}

	@Test
	void indexesBasicValuesAndPropertiesByTypedRole(DomainModelScope scope) {
		final MetadataImplementor metadata = scope.getDomainModel();
		final var entity = metadata.getEntityBinding( IndexedEntity.class.getName() );
		final var property = entity.getProperty( "name" );
		final MappingRole role = property.getMappingRole();
		final var index = MappingModelGraphIndex.from( metadata );

		assertThat( role ).isNotNull();
		assertThat( index.property( role ) ).isSameAs( property );
		assertThat( index.basicValuesByRole() ).containsEntry(
				role,
				List.of( (org.hibernate.mapping.BasicValue) property.getValue() )
		);
		assertThat( index.role( (org.hibernate.mapping.BasicValue) property.getValue() ) ).isEqualTo( role );
	}

	@Test
	void missingIntrinsicPropertyRoleIsRejected(DomainModelScope scope) {
		final MetadataImplementor metadata = scope.getDomainModel();
		final var property = metadata.getEntityBinding( IndexedEntity.class.getName() ).getIdentifierProperty();
		final var value = (AppliedMappingPart) property.getValue();
		final MappingRole propertyRole = property.getMappingRole();
		final MappingRole valueRole = value.getMappingRole();
		property.setMappingRole( null );
		value.setMappingRole( null );
		try {
			assertThatThrownBy( () -> MappingModelGraphIndex.from( metadata ) )
					.isInstanceOf( IllegalStateException.class )
					.hasMessageContaining( "missing intrinsic mapping role" );
		}
		finally {
			property.setMappingRole( propertyRole );
			value.setMappingRole( valueRole );
		}
	}

	@Test
	void inconsistentIntrinsicPropertyRoleIsRejected(DomainModelScope scope) {
		final MetadataImplementor metadata = scope.getDomainModel();
		final var property = metadata.getEntityBinding( IndexedEntity.class.getName() ).getProperty( "name" );
		final MappingRole role = property.getMappingRole();
		property.setMappingRole( MappingRole.entity( "other" ).appendAttribute( "name" ) );
		try {
			assertThatThrownBy( () -> MappingModelGraphIndex.from( metadata ) )
					.isInstanceOf( IllegalStateException.class )
					.hasMessageContaining( "Structurally inconsistent property" )
					.hasMessageContaining( "entity:other#attribute:name" );
		}
		finally {
			property.setMappingRole( role );
		}
	}

	@Test
	void unknownRuntimeAttributeRoleIsRejected(DomainModelScope scope) {
		final MappingRole role = MappingRole.entity( "missing" ).appendAttribute( "name" );
		final var snapshot = new RuntimeMappingHandoffSnapshot(
				Map.of( role, new AttributeUsageHandoff( null, null, null ) ),
				Set.of(),
				Map.of(),
				new JpaStaticMetamodelInjectionSource( List.of() )
		);

		assertThatThrownBy( () -> snapshot.resolveAgainst( scope.getDomainModel() ) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessageContaining( "attribute handoff" )
				.hasMessageContaining( role.getFullPath() );
	}

	@Test
	void unknownRuntimeEmbeddableRoleIsRejected(DomainModelScope scope) {
		final MappingRole role = MappingRole.entity( "missing" ).appendAttribute( "details" );
		final var snapshot = new RuntimeMappingHandoffSnapshot(
				Map.of(),
				Set.of( role ),
				Map.of(),
				new JpaStaticMetamodelInjectionSource( List.of() )
		);

		assertThatThrownBy( () -> snapshot.resolveAgainst( scope.getDomainModel() ) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessageContaining( "embeddable handoff" )
				.hasMessageContaining( role.getFullPath() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void unresolvedBasicValueFailsHandoffValidation(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		final var property = metadata.getEntityBinding( IndexedEntity.class.getName() ).getProperty( "name" );
		final var original = property.getValue();
		final var unresolved = new BasicValue( (MetadataBuildingContext) null );
		unresolved.setMappingRole( property.getMappingRole() );
		property.setValue( unresolved );
		try {
			final var snapshot = new RuntimeMappingHandoffSnapshot(
						Map.of(), Set.of(), Map.of(), new JpaStaticMetamodelInjectionSource( List.of() )
			);
			assertThatThrownBy( () -> snapshot.resolveAgainst( metadata ) )
					.isInstanceOf( IllegalStateException.class )
					.hasMessageContaining( "completed basic value resolution" )
					.hasMessageContaining( property.getMappingRole().getFullPath() );
		}
		finally {
			property.setValue( original );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void missingAndExtraneousJsonRequirementsAreRejected() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, JsonRoot.class, JsonText.class );
			final var missing = new RuntimeMappingHandoffSnapshot(
					Map.of(), Set.of(), Map.of(), new JpaStaticMetamodelInjectionSource( List.of() )
			);
			assertThatThrownBy( () -> missing.resolveAgainst( metadata ) )
					.isInstanceOf( IllegalStateException.class ).hasMessageContaining( "JSON requirements" ).hasMessageContaining( "payload" );
			final var role = MappingRole.entity( "missing" ).appendAttribute( "payload" );
			final var extra = new RuntimeMappingHandoffSnapshot(
					Map.of(), Set.of(), Map.of( role, new FactoryScopedJsonRequirement( "missing declaration" ) ),
					new JpaStaticMetamodelInjectionSource( List.of() )
			);
			assertThatThrownBy( () -> extra.resolveAgainst( metadata ) )
					.isInstanceOf( IllegalStateException.class ).hasMessageContaining( role.getFullPath() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void missingAndExtraneousEncryptionDeclarationsAreRejected(DomainModelScope scope) {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, EncryptedEntity.class );
			final var missing = new RuntimeMappingHandoffSnapshot(
					Map.of(), Set.of(), Map.of(), new JpaStaticMetamodelInjectionSource( List.of() )
			);
			assertThatThrownBy( () -> missing.resolveAgainst( metadata ) )
					.isInstanceOf( IllegalStateException.class ).hasMessageContaining( "encryption declarations" );
			final var role = MappingRole.entity( "missing" ).appendAttribute( "secret" );
			final var extra = new RuntimeMappingHandoffSnapshot(
					Map.of(), Set.of(), Map.of(), new JpaStaticMetamodelInjectionSource( List.of() ),
					Map.of( role, new EncryptedAttributeDeclaration( "missing", false, "context", null ) )
			);
			assertThatThrownBy( () -> extra.resolveAgainst( scope.getDomainModel() ) )
					.isInstanceOf( IllegalStateException.class ).hasMessageContaining( "encryption declarations" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void encryptionPreparationRejectsAnExtraneousIndexColumn() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = (ResolvedMappingImplementor) MetadataBuildingTestHelper.buildMetadata( registry, EncryptedEntity.class );
			final var value = (BasicValue) metadata.getEntityBinding( EncryptedEntity.class.getName() ).getProperty( "secret" ).getValue();
			final var column = (Column) value.getColumn();
			column.setIndexColumn( column );
			try {
				assertThatThrownBy( () -> EncryptionIntegrator.prepare(
						metadata, metadata.getResolvedMapping().runtimeMappingHandoff(), Map.of()
				) ).isInstanceOf( IllegalStateException.class ).hasMessageContaining( "noncanonical index column" );
			}
			finally {
				column.setIndexColumn( null );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void columnTransformationRecipesFreezeSqlAndRequireTheirDeclarations() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, IndexedEntity.class );
			final var entity = metadata.getEntityBinding( IndexedEntity.class.getName() );
			final var column = (Column) ((BasicValue) entity.getProperty( "name" ).getValue()).getColumn();
			column.setValueTransformer( new SqlColumnTransformer( null, "upper(?)" ) );
			final var graph = new ColumnNameLifecycle();
			graph.addEntity( entity );
			final var snapshot = ColumnTransformationSnapshot.capture( graph, metadata.getTypeConfiguration() );
			column.setValueTransformer( new SqlColumnTransformer( null, "lower(?)" ) );
			snapshot.restore( graph, metadata.getTypeConfiguration(), metadata.getDatabase().getDialect() );
			final var restored = (Column.SharedTransformerFactory) column.getDeclaredValueTransformerFactory();
			assertThat( ((SqlColumnTransformer) restored.transformer()).writeTemplate() ).isEqualTo( "upper(?)" );
			column.setValueTransformerFactory( null );
			assertThatThrownBy( () -> snapshot.restore(
					graph,
					metadata.getTypeConfiguration(),
					metadata.getDatabase().getDialect()
			) ).isInstanceOf( IllegalStateException.class ).hasMessageContaining( "Noncanonical" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void newColumnTransformationRequiresAnArchivedRecipe() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, IndexedEntity.class );
			final var entity = metadata.getEntityBinding( IndexedEntity.class.getName() );
			final var column = (Column) ((BasicValue) entity.getProperty( "name" ).getValue()).getColumn();
			final var graph = new ColumnNameLifecycle();
			graph.addEntity( entity );
			final var snapshot = ColumnTransformationSnapshot.capture( graph, metadata.getTypeConfiguration() );
			column.setValueTransformer( new SqlColumnTransformer( null, "upper(?)" ) );
			assertThatThrownBy( () -> snapshot.restore(
					graph,
					metadata.getTypeConfiguration(),
					metadata.getDatabase().getDialect()
			) ).isInstanceOf( IllegalStateException.class ).hasMessageContaining( "Missing archived transformation" )
					.hasMessageContaining( column.getName() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void identifierTransformationsRejectCyclesAndExternalColumns() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, IndexedEntity.class );
			final var entity = metadata.getEntityBinding( IndexedEntity.class.getName() );
			final var id = entity.getIdentifier().getColumns().get( 0 );
			final var name = entity.getProperty( "name" ).getValue().getColumns().get( 0 );
			final var graph = new ColumnNameLifecycle();
			graph.addEntity( entity );
			id.setValueTransformerFactory( new Column.IdentifierTransformerFactory( name ) );
			name.setValueTransformerFactory( new Column.IdentifierTransformerFactory( id ) );
			assertThatThrownBy( () -> ColumnTransformationSnapshot.capture( graph, metadata.getTypeConfiguration() ) )
					.isInstanceOf( IllegalStateException.class ).hasMessageContaining( "Cyclic or noncanonical" );
			name.setValueTransformerFactory( null );
			id.setValueTransformerFactory( new Column.IdentifierTransformerFactory( new Column( name.getPhysicalName() ) ) );
			assertThatThrownBy( () -> ColumnTransformationSnapshot.capture( graph, metadata.getTypeConfiguration() ) )
					.isInstanceOf( IllegalStateException.class ).hasMessageContaining( "Cyclic or noncanonical" )
					.hasMessageContaining( id.getName() );
		}
	}

	@Entity(name = "HandoffEncrypted")
	static class EncryptedEntity {
		@Id
		Long id;
		@Encrypted
		String secret;
	}

	@Entity(name = "HandoffJsonRoot")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	static class JsonRoot<T> {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		T payload;
	}

	@Entity(name = "HandoffJsonText")
	static class JsonText extends JsonRoot<String> {
	}

	@Entity(name = "IndexedEntity")
	static class IndexedEntity {
		@Id
		private Long id;
		private String name;
	}
}
