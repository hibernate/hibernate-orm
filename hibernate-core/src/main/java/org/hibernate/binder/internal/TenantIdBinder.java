package org.hibernate.binder.internal;

import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.annotations.TenantId;
import org.hibernate.binder.AttributeBinder;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.model.internal.OptionalDeterminationSecondPass;
import org.hibernate.context.spi.MultiTenancy;
import org.hibernate.dialect.rowsecurity.internal.RowLevelSecurityDdlMaterializer;
import org.hibernate.dialect.rowsecurity.spi.RowLevelSecurity;
import org.hibernate.dialect.rowsecurity.spi.TenantIdentifierSource;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;

import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_CREDENTIALS_MAPPER;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

/**
 * Sets up filters associated with a {@link TenantId} field
 *
 * @author Gavin King
 */
public class TenantIdBinder implements AttributeBinder<TenantId> {

	public static final String FILTER_NAME = "_tenantId";
	public static final String PARAMETER_NAME = "tenantId";

	@Override
	public void bind(
			TenantId tenantId,
			MetadataBuildingContext buildingContext,
			PersistentClass persistentClass,
			Property property) {
		final var collector = buildingContext.getMetadataCollector();
		final var tenantIdType =
				collector.getTypeConfiguration().getBasicTypeRegistry()
						.getRegisteredType( property.getReturnedClassName() );
		final var filterDefinition = collector.getFilterDefinition( FILTER_NAME );
		if ( filterDefinition == null ) {
			collector.addFilterDefinition(
					new FilterDefinition(
							FILTER_NAME,
							"",
							false,
							true,
							singletonMap( PARAMETER_NAME, tenantIdType ),
							emptyMap()
					)
			);
		}
		else {
			final var tenantIdTypeJtd = tenantIdType.getJavaTypeDescriptor();
			final var jdbcMapping = filterDefinition.getParameterJdbcMapping( PARAMETER_NAME );
			assert jdbcMapping != null;
			final var parameterJavaType = jdbcMapping.getJavaTypeDescriptor();
			if ( !parameterJavaType.getJavaTypeClass()
					.equals( tenantIdTypeJtd.getJavaTypeClass() ) ) {
				throw new MappingException(
						"all @TenantId fields must have the same type: "
								+ parameterJavaType.getTypeName()
								+ " differs from "
								+ tenantIdTypeJtd.getTypeName()
				);
			}
		}
		persistentClass.setTenantIdProperty( property );
		persistentClass.addFilter(
				FILTER_NAME,
				columnNameOrFormula( property )
						+ " = :"
						+ PARAMETER_NAME,
				true,
				emptyMap(),
				emptyMap()
		);

		if ( isRowLevelSecurityEnabled( buildingContext ) ) {
			addRowLevelSecurity(
					collector.getDatabase().getDialect().getRowLevelSecurity(),
					collector,
					buildingContext,
					persistentClass,
					property
			);
		}

		property.resetUpdateable( false );
		property.resetOptional( false );
	}

	private static boolean isRowLevelSecurityEnabled(MetadataBuildingContext buildingContext) {
		return getBoolean(
				MULTI_TENANT_RLS_ENABLED,
				buildingContext.getBootstrapContext().getConfigurationService().getSettings(),
				true
		);
	}

	private static void addRowLevelSecurity(
			RowLevelSecurity rowLevelSecurity,
			InFlightMetadataCollector collector,
			MetadataBuildingContext buildingContext,
			@Nonnull PersistentClass persistentClass,
			Property property) {
		if ( rowLevelSecurity.supportsRowLevelSecurity() ) {
			final var table = property.getValue().getTable();
			if ( property.getSelectables().get( 0 ) instanceof Column column ) {
				final var tenantIdentifierSource =
						hasTenantCredentialsMapper( buildingContext )
								&& rowLevelSecurity.supportsTenantIdentifierSource( TenantIdentifierSource.DATABASE_USER )
							? TenantIdentifierSource.DATABASE_USER
							: TenantIdentifierSource.SESSION;
				final var settings = buildingContext.getBootstrapContext().getConfigurationService().getSettings();
				addRowLevelSecurity( rowLevelSecurity, tenantIdentifierSource, table, column, collector, settings );
				// A history table or audit log table holds copies of the rows of the table,
				// and is only given its columns in a second pass
				collector.addSecondPass( (OptionalDeterminationSecondPass) ignored -> {
					final var auxiliaryTable = auxiliaryTable( persistentClass, table );
					if ( auxiliaryTable != null && auxiliaryTable != table ) {
						final var auxiliaryColumn = auxiliaryTable.getColumn( column );
						if ( auxiliaryColumn != null ) {
							addRowLevelSecurity( rowLevelSecurity, tenantIdentifierSource,
									auxiliaryTable, auxiliaryColumn, collector, settings );
						}
					}
				} );
			}
		}
	}

	private static void addRowLevelSecurity(
			@Nonnull RowLevelSecurity rowLevelSecurity,
			@Nonnull TenantIdentifierSource tenantIdentifierSource,
			@Nonnull Table table,
			@Nonnull Column column,
			@Nonnull InFlightMetadataCollector collector,
			@Nonnull Map<String, Object> settings) {
		if ( table.isPhysicalTable() && !table.isView() ) {
			RowLevelSecurityDdlMaterializer.materialize(
					rowLevelSecurity,
					tenantIdentifierSource,
					table,
					column,
					collector,
					settings
			);
		}
	}

	/**
	 * The history table or audit log table of the given table of the entity, if it has one.
	 */
	@Nullable
	private static Table auxiliaryTable(@Nonnull PersistentClass persistentClass, @Nonnull Table table) {
		if ( persistentClass.getTable() == table ) {
			final var auxiliaryTable = persistentClass.getAuxiliaryTable();
			return auxiliaryTable != null ? auxiliaryTable : persistentClass.getRootClass().getAuxiliaryTable();
		}
		for ( var join : persistentClass.getJoins() ) {
			if ( join.getTable() == table ) {
				return join.getAuxiliaryTable();
			}
		}
		return null;
	}

	private static boolean hasTenantCredentialsMapper(MetadataBuildingContext buildingContext) {
		final var bootstrapContext = buildingContext.getBootstrapContext();
		return bootstrapContext.getConfigurationService().getSettings()
					.get( MULTI_TENANT_CREDENTIALS_MAPPER ) != null
			|| bootstrapContext.getServiceRegistry().requireService( MultiTenancy.class )
					.getTenantCredentialsMapper() != null;
	}

	private String columnNameOrFormula(Property property) {
		if ( property.getColumnSpan() != 1 ) {
			throw new MappingException( "@TenantId attribute must be mapped to a single column or formula" );
		}
		final var selectable = property.getSelectables().get( 0 );
		if ( selectable instanceof Formula formula ) {
			return formula.getFormula();
		}
		else if ( selectable instanceof Column column ) {
			return column.getName();
		}
		else {
			throw new AssertionFailure( "@TenantId attribute must be mapped to a column or formula" );
		}
	}

}
