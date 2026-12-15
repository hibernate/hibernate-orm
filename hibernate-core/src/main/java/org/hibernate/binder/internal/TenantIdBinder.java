package org.hibernate.binder.internal;

import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.mapping.internal.binders.StateManagementBindingPhase;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.dialect.rowsecurity.internal.RowLevelSecurityDdlMaterializer;
import org.hibernate.dialect.rowsecurity.spi.RowLevelSecurity;
import org.hibernate.dialect.rowsecurity.spi.TenantIdentifierSource;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PhysicalTable;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;

import static java.util.Collections.emptyMap;
import static org.hibernate.context.spi.MultiTenancy.getTenantCredentialsMapper;
import static java.util.Collections.singletonMap;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_CREDENTIALS_MAPPER;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

/**
 * Sets up filters associated with a {@link TenantId} field
 *
 * @author Gavin King
 */
public class TenantIdBinder {

	public static final String FILTER_NAME = "_tenantId";
	public static final String PARAMETER_NAME = "tenantId";

	public void bind(
			PersistentClass persistentClass,
			Property property,
			MetadataBuildingContext buildingContext,
			BindingState bindingState) {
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
				columnNameOrFormula( property, collector.getDatabase().getDialect() )
						+ " = :"
						+ PARAMETER_NAME,
				true,
				emptyMap(),
				emptyMap()
		);

		if ( isRowLevelSecurityEnabled( buildingContext ) ) {
			bindingState.addStateManagementFinalizer(
					() -> addRowLevelSecurity( persistentClass, property, buildingContext, bindingState )
			);
		}

		property.resetUpdateable( false );
		property.resetOptional( false );
	}

	private static boolean isRowLevelSecurityEnabled(MetadataBuildingContext buildingContext) {
		return getBoolean(
				MULTI_TENANT_RLS_ENABLED,
				buildingContext.getConfigurationService().getSettings(),
				true
		);
	}

	/**
	 * Adds row-level security to the table holding the given tenant id property,
	 * and to the history table or audit log table of that table, if it has one.
	 */
	public static void addRowLevelSecurity(
			@Nonnull PersistentClass persistentClass,
			@Nonnull Property property,
			@Nonnull MetadataBuildingContext buildingContext,
			@Nonnull BindingState bindingState) {
		final var collector = buildingContext.getMetadataCollector();
		final var rowLevelSecurity = collector.getDatabase().getDialect().getRowLevelSecurity();
		if ( rowLevelSecurity.supportsRowLevelSecurity()
				&& property.getSelectables().get( 0 ) instanceof Column column
				&& property.getValue().getColumnContainer() instanceof Table table ) {
			final var tenantIdentifierSource =
					hasTenantCredentialsMapper( buildingContext )
							&& rowLevelSecurity.supportsTenantIdentifierSource( TenantIdentifierSource.DATABASE_USER )
						? TenantIdentifierSource.DATABASE_USER
						: TenantIdentifierSource.SESSION;
			final var settings = buildingContext.getBootstrapContext().getConfigurationService().getSettings();
			addRowLevelSecurity( rowLevelSecurity, tenantIdentifierSource, table, column, collector, settings );
			// A history table or audit log table holds copies of the rows of the table,
			// and is only created or given its columns by a state management finalizer.
			// A finalizer registered by a finalizer runs after those already registered.
			final var auxiliaryTableFinalizer =
					new AuxiliaryTableFinalizer(
							rowLevelSecurity,
							tenantIdentifierSource,
							persistentClass,
							table,
							column,
							collector,
							settings
					);
			bindingState.addStateManagementFinalizer(
					() -> bindingState.addStateManagementFinalizer( auxiliaryTableFinalizer )
			);
		}
	}

	private record AuxiliaryTableFinalizer(
			RowLevelSecurity rowLevelSecurity,
			TenantIdentifierSource tenantIdentifierSource,
			PersistentClass persistentClass,
			Table table,
			Column column,
			InFlightMetadataCollector collector,
			Map<String, Object> settings) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			final var auxiliaryTable = auxiliaryTable( persistentClass, table );
			if ( auxiliaryTable != null && auxiliaryTable != table ) {
				final var auxiliaryColumn = auxiliaryTable.getColumn( column );
				if ( auxiliaryColumn != null ) {
					addRowLevelSecurity( rowLevelSecurity, tenantIdentifierSource,
							auxiliaryTable, auxiliaryColumn, collector, settings );
				}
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
		if ( table instanceof PhysicalTable physicalTable && table.isPhysicalTable() && !table.isView() ) {
			RowLevelSecurityDdlMaterializer.materialize(
					rowLevelSecurity,
					tenantIdentifierSource,
					physicalTable,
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
		final var settings = buildingContext.getConfigurationService().getSettings();
		return settings.get( MULTI_TENANT_CREDENTIALS_MAPPER ) != null
			|| getTenantCredentialsMapper( settings, buildingContext.getStandardServiceRegistry() ) != null;
	}

	private String columnNameOrFormula(Property property, org.hibernate.dialect.Dialect dialect) {
		if ( property.getColumnSpan() != 1 ) {
			throw new MappingException( "@TenantId attribute must be mapped to a single column or formula" );
		}
		final var selectable = property.getSelectables().get( 0 );
		if ( selectable instanceof Formula formula ) {
			return formula.getFormula();
		}
		else if ( selectable instanceof Column column ) {
			return column.getQuotedName( dialect );
		}
		else {
			throw new AssertionFailure( "@TenantId attribute must be mapped to a column or formula" );
		}
	}

}
