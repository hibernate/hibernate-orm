package org.hibernate.boot.mapping.internal.context;

import java.util.EnumSet;

import org.hibernate.boot.mapping.internal.xml.PersistenceUnitMetadata;
import org.hibernate.boot.spi.EffectiveMappingDefaults;
import org.hibernate.boot.spi.GlobalMappingDefaults;
import org.hibernate.property.access.spi.BuiltInPropertyAccessStrategies;

import jakarta.persistence.AccessType;
import jakarta.persistence.CascadeType;

import static org.hibernate.internal.util.NullnessHelper.coalesce;
import static org.hibernate.internal.util.NullnessHelper.coalesceSuppliedValues;

/**
 * Base set of defaults for all mappings
 *
 * @author Steve Ebersole
 */
public class RootMappingDefaults implements EffectiveMappingDefaults {
	private final GlobalMappingDefaults mappingDefaults;
	private final PersistenceUnitMetadata persistenceUnitMetadata;

	private final String packageName;
	private final boolean autoImport;

	private final EnumSet<CascadeType> cascadeTypes;

	private final AccessType propertyAccessType;
	private final String propertyAccessStrategyName;

	private final org.hibernate.cache.spi.access.AccessType cacheAccessType;

	private final boolean entityLaziness;
	private final boolean collectionLaziness;

	private final String idColumnName;
	private final String discriminatorColumnName;
	private final String tenantIdColumnName;

	public RootMappingDefaults(
			GlobalMappingDefaults mappingDefaults,
			PersistenceUnitMetadata persistenceUnitMetadata) {
		this.mappingDefaults = mappingDefaults;
		this.persistenceUnitMetadata = persistenceUnitMetadata;

		this.packageName = mappingDefaults.getImplicitPackageName();
		this.autoImport = mappingDefaults.isAutoImportEnabled();

		this.cascadeTypes = persistenceUnitMetadata.getDefaultCascadeTypes();

		this.propertyAccessStrategyName = coalesceSuppliedValues(
				mappingDefaults::getImplicitPropertyAccessorName,
				persistenceUnitMetadata::getDefaultAccessStrategyName
		);
		this.propertyAccessType = coalesce(
				persistenceUnitMetadata.getAccessType(),
				accessTypeFromDefaultAccessor( propertyAccessStrategyName )
		);

		this.cacheAccessType = mappingDefaults.getImplicitCacheAccessType();

		this.entityLaziness = mappingDefaults.areEntitiesImplicitlyLazy();
		this.collectionLaziness = mappingDefaults.areCollectionsImplicitlyLazy();

		this.idColumnName = coalesce(
				mappingDefaults.getImplicitIdColumnName(),
				DEFAULT_IDENTIFIER_COLUMN_NAME
		);
		this.discriminatorColumnName = coalesce(
				mappingDefaults.getImplicitDiscriminatorColumnName(),
				DEFAULT_DISCRIMINATOR_COLUMN_NAME
		);
		this.tenantIdColumnName = coalesce(
				mappingDefaults.getImplicitTenantIdColumnName(),
				DEFAULT_TENANT_IDENTIFIER_COLUMN_NAME
		);
	}

	@Override
	public String getDefaultCatalogName() {
		return coalesceSuppliedValues(
				mappingDefaults::getImplicitCatalogName,
				persistenceUnitMetadata::getDefaultCatalog
		);
	}

	@Override
	public String getDefaultSchemaName() {
		return coalesceSuppliedValues(
				mappingDefaults::getImplicitSchemaName,
				persistenceUnitMetadata::getDefaultSchema
		);
	}

	@Override
	public boolean isDefaultQuoteIdentifiers() {
		return mappingDefaults.shouldImplicitlyQuoteIdentifiers() || persistenceUnitMetadata.useQuotedIdentifiers();
	}

	@Override
	public String getDefaultIdColumnName() {
		return idColumnName;
	}

	@Override
	public String getDefaultDiscriminatorColumnName() {
		return discriminatorColumnName;
	}

	@Override
	public String getDefaultTenantIdColumnName() {
		return tenantIdColumnName;
	}

	@Override
	public String getDefaultPackageName() {
		return packageName;
	}

	@Override
	public boolean isDefaultAutoImport() {
		return autoImport;
	}

	@Override
	public EnumSet<CascadeType> getDefaultCascadeTypes() {
		return cascadeTypes;
	}

	@Override
	public AccessType getDefaultPropertyAccessType() {
		return propertyAccessType;
	}

	@Override
	public String getDefaultAccessStrategyName() {
		return propertyAccessStrategyName;
	}

	@Override
	public boolean isDefaultEntityLaziness() {
		return entityLaziness;
	}

	@Override
	public boolean isDefaultCollectionLaziness() {
		return collectionLaziness;
	}

	@Override
	public org.hibernate.cache.spi.access.AccessType getDefaultCacheAccessType() {
		return cacheAccessType;
	}

	private static AccessType accessTypeFromDefaultAccessor(String defaultAccessStrategyName) {
		if ( defaultAccessStrategyName == null ) {
			return null;
		}

		final BuiltInPropertyAccessStrategies builtInStrategy =
				BuiltInPropertyAccessStrategies.interpret( defaultAccessStrategyName );
		if ( builtInStrategy == BuiltInPropertyAccessStrategies.BASIC ) {
			return AccessType.PROPERTY;
		}
		if ( builtInStrategy == BuiltInPropertyAccessStrategies.FIELD ) {
			return AccessType.FIELD;
		}

		return null;
	}

}
