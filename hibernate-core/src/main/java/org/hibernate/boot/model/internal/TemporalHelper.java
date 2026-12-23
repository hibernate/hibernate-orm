package org.hibernate.boot.model.internal;

import org.hibernate.boot.model.naming.internal.ImplicitNamingSourceHelper;

import org.hibernate.mapping.PhysicalTable;

import org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.annotations.Temporal;
import org.hibernate.boot.mapping.internal.binders.StateManagementBindingPhase;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.context.MappingResolutionState;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionBuilder;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionDetails;
import org.hibernate.boot.mapping.internal.sources.BasicValueSource;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.PhysicalNamingStrategy;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.NamedAuxiliaryDatabaseObject;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.temporal.spi.TemporalTableAuxiliaryObject;
import org.hibernate.dialect.temporal.spi.TemporalTableDdlRequest;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.CheckConstraint;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.JoinedSubclass;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PrimaryKey;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Stateful;
import org.hibernate.mapping.Subclass;
import org.hibernate.mapping.Table;
import org.hibernate.persister.state.internal.HistoryStateManagement;
import org.hibernate.persister.state.internal.NativeTemporalStateManagement;
import org.hibernate.persister.state.internal.TemporalStateManagement;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.temporal.TemporalTableStrategy;

import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.temporal.TemporalTableStrategy.AUTO;
import static org.hibernate.temporal.TemporalTableStrategy.NATIVE;
import static org.hibernate.temporal.TemporalTableStrategy.SINGLE_TABLE;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static java.util.Collections.emptySet;

/**
 * Helper for dealing with {@link org.hibernate.annotations.Temporal}.
 */
public class TemporalHelper {

	public static final String ROW_START = "rowStart";
	public static final String ROW_END = "rowEnd";

	public static void bindTemporalColumns(
			Temporal temporal,
			Stateful target,
			Table table,
			Temporal.HistoryTable historyTable,
			Temporal.HistoryPartitioning historyPartitioning,
			MetadataBuildingContext context,
			BindingState bindingState) {
		if ( !(table instanceof PhysicalTable) ) {
			return;
		}

		final var collector = context.getMetadataCollector();
		final boolean partitioned = historyPartitioning != null;
		final String currentPartitionName =
				partitioned
						? inferredPartitionName( historyPartitioning.currentPartition(),
								"current", table, collector )
						: null;
		final String historyPartitionName =
				partitioned
						? inferredPartitionName( historyPartitioning.historyPartition(),
								"history", table, collector )
						: null;

		final int secondPrecision = temporal.secondPrecision();
		final Integer precision = secondPrecision == -1 ? null : secondPrecision;
		final var rowStartColumn =
				createTemporalColumn( temporal.rowStart(),
						table, false, precision, context, bindingState );
		final var rowEndColumn =
				createTemporalColumn( temporal.rowEnd(),
						table, true, precision, context, bindingState );
		handleTemporalColumnGeneration( rowStartColumn, rowEndColumn, context );

		final var temporalTable =
				context.getTemporalTableStrategy() == TemporalTableStrategy.HISTORY_TABLE
						? createHistoryTable( table, historyTable, context )
						: table;
		temporalTable.addColumn( rowStartColumn );
		temporalTable.addColumn( rowEndColumn );
		enableTemporal( target, context.getTemporalTableStrategy(),
				rowStartColumn, rowEndColumn, temporalTable, partitioned,
				collector.getDatabase().getDialect() );

		addExtraDeclarationsAndOptions(
				temporalTable,
				rowStartColumn,
				rowEndColumn,
				partitioned,
				currentPartitionName,
				historyPartitionName,
				context
		);
		addTemporalCheckConstraint( temporalTable, rowStartColumn, rowEndColumn, context );
		addAuxiliaryObjects(
				temporalTable,
				rowStartColumn,
				rowEndColumn,
				partitioned,
				currentPartitionName,
				historyPartitionName,
				context
		);
		addFinalizer( target, context, bindingState );
	}

	static void enableTemporal(
			Stateful model,
			TemporalTableStrategy temporalTableStrategy,
			Column rowStartColumn, Column rowEndColumn,
			Table temporalTable, boolean partitioned,
			Dialect dialect) {
		model.addAuxiliaryColumn( ROW_START, rowStartColumn );
		model.addAuxiliaryColumn( ROW_END, rowEndColumn );
		model.setAuxiliaryTable( temporalTable );
		model.setMainTablePartitioned( partitioned );
		model.setStateManagementType( switch ( temporalTableStrategy ) {
			case NATIVE -> NativeTemporalStateManagement.class;
			case SINGLE_TABLE -> TemporalStateManagement.class;
			case HISTORY_TABLE -> HistoryStateManagement.class;
			case AUTO -> throw new IllegalArgumentException();
		} );
		if ( temporalTableStrategy == SINGLE_TABLE ) {
			model.setAuxiliaryColumnInPrimaryKey( ROW_START );
		}
		model.setPrimaryKeyDisabled( dialect.getTemporalTableSupport()
				.suppressesTemporalTablePrimaryKeys( partitioned ) );
	}

	private static Class<?> getChangesetIdType(MetadataBuildingContext context) {
		return context.getChangesetCoordinator().getIdentifierType();
	}

	private static String inferredPartitionName(
			String partitionName, String suffix, Table table, InFlightMetadataCollector collector) {
		return partitionName == null || partitionName.isBlank()
				? collector.getLogicalTableName( table ) + '_' + suffix
				: partitionName;
	}

	private static void addFinalizer(Stateful target, MetadataBuildingContext context, BindingState bindingState) {
		if ( context.getTemporalTableStrategy() == TemporalTableStrategy.HISTORY_TABLE ) {
			bindingState.addStateManagementFinalizer( new HistoryTableFinalizer( target, context ) );
		}
	}

	public static void bindSubclassTemporalTables(@Nonnull RootClass rootClass, @Nonnull MetadataBuildingContext context) {
		for ( var subclass : rootClass.getSubclasses() ) {
			final var table = context.getTemporalTableStrategy() == SINGLE_TABLE
					? subclass.getTable()
					: createSubclassHistoryTable( subclass, context );
			final var startingColumn = rootClass.getAuxiliaryColumn( ROW_START ).clone();
			final var endingColumn = rootClass.getAuxiliaryColumn( ROW_END ).clone();
			table.addColumn( startingColumn );
			table.addColumn( endingColumn );
			subclass.setAuxiliaryTable( table );
			addExtraDeclarationsAndOptions( table, startingColumn, endingColumn, false, null, null, context );
			addTemporalCheckConstraint( table, startingColumn, endingColumn, context );
			addAuxiliaryObjects( table, startingColumn, endingColumn, false, null, null, context );
			if ( table == subclass.getTable() ) {
				table.getPrimaryKey().addColumn( startingColumn );
			}
			else {
				createEntityHistoryPrimaryKey(
						subclass,
						table,
						startingColumn,
						context.getMetadataCollector().getDatabase().getDialect()
				);
			}
		}
	}

	private static Table createSubclassHistoryTable(
			@Nonnull Subclass subclass,
			@Nonnull MetadataBuildingContext context
	) {
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		final var classDetails =
				subclass.getClassName() == null
						? null
						: modelsContext.getClassDetailsRegistry()
								.getClassDetails( subclass.getClassName() );
		return createHistoryTable(
				subclass.getTable(),
				classDetails == null ? null : classDetails.getDirectAnnotationUsage( Temporal.HistoryTable.class ),
				context
		);
	}

	private record HistoryTableFinalizer(
			Stateful target,
			MetadataBuildingContext context) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			copyTableColumns( target.getMainTable(), target.getAuxiliaryTable() );
			createHistoryTablePrimaryKey(
					target,
					context.getMetadataCollector().getDatabase().getDialect()
			);
		}
	}

	public static void bindSubclassHistoryTables(RootClass rootClass, MetadataBuildingContext context) {
		for ( var subclass : rootClass.getSubclasses() ) {
			bindSubclassHistoryTable( rootClass, subclass, context );
		}
	}

	private static void bindSubclassHistoryTable(
			RootClass rootClass,
			Subclass subclass,
			MetadataBuildingContext context) {
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		final var classDetails =
				subclass.getClassName() == null
						? null
						: modelsContext.getClassDetailsRegistry()
								.getClassDetails( subclass.getClassName() );
		final var historyTable =
				createHistoryTable(
						subclass.getTable(),
						classDetails == null
								? null
								: classDetails.getDirectAnnotationUsage( Temporal.HistoryTable.class ),
						context
				);
		final var startingColumn = rootClass.getAuxiliaryColumn( ROW_START ).clone();
		final var endingColumn = rootClass.getAuxiliaryColumn( ROW_END ).clone();
		historyTable.addColumn( startingColumn );
		historyTable.addColumn( endingColumn );
		subclass.setAuxiliaryTable( historyTable );
		addExtraDeclarationsAndOptions( historyTable, startingColumn, endingColumn, false, null, null, context );
		addTemporalCheckConstraint( historyTable, startingColumn, endingColumn, context );
		addAuxiliaryObjects( historyTable, startingColumn, endingColumn, false, null, null, context );
		createEntityHistoryPrimaryKey( subclass, historyTable, startingColumn,
				context.getMetadataCollector().getDatabase().getDialect() );
	}

	private static Table createHistoryTable(
			Table table,
			Temporal.HistoryTable temporalHistoryTable,
			MetadataBuildingContext context) {
		final var collector = context.getMetadataCollector();
		final String explicitHistoryTableName =
				temporalHistoryTable == null ? null : temporalHistoryTable.name();
		final boolean hasExplicitHistoryTableName = !isBlank( explicitHistoryTableName );
		final String historyTableName =
				hasExplicitHistoryTableName
						? explicitHistoryTableName
						: collector.getLogicalTableName( table )
								+ "_history";
		final boolean explicitHistoryName =
				hasExplicitHistoryTableName
						|| ImplicitNamingSourceHelper.tableName( table ).isExplicit();
		final var historyTable = collector.addTable(
				table.getSchema(),
				table.getCatalog(),
				historyTableName,
				table.getSubselect(),
				table.isAbstract(),
				context,
				explicitHistoryName
		);
		collector.addTableNameBinding( ImplicitNamingSourceHelper.tableName( table ), historyTable );
		copyTableColumns( table, historyTable );
		return historyTable;
	}

	private static void copyTableColumns(Table sourceTable, Table targetTable) {
		for ( var column : sourceTable.getColumns() ) {
			copyColumn( targetTable, column );
		}
	}

	private static void copyColumn(Table targetTable, Column column) {
		final var targetColumn = targetTable.getColumn( column );
		if ( targetColumn == null ) {
			final var columnCopy = column.clone();
			columnCopy.copy( column );
			removeUniqueConstraint( columnCopy );
			targetTable.addColumn( columnCopy );
		}
		else {
			targetColumn.copy( column );
			removeUniqueConstraint( targetColumn );
		}
	}

	private static void removeUniqueConstraint(Column column) {
		column.setUnique( false );
		column.setUniqueKeyName( null );
	}

	private static void createHistoryTablePrimaryKey(
			Stateful target,
			Dialect dialect) {
		final var historyTable = target.getAuxiliaryTable();
		final var startingColumn = target.getAuxiliaryColumn( ROW_START );
		if ( target instanceof RootClass rootClass ) {
			createEntityHistoryPrimaryKey( rootClass, historyTable, startingColumn, dialect );
		}
		else if ( target instanceof Collection collection ) {
			final var table = collection.getCollectionTable();
			final var sourcePrimaryKey = table == null ? null : table.getPrimaryKey();
			if ( sourcePrimaryKey != null ) {
				final var primaryKey = new PrimaryKey( historyTable );
				addColumnsByName( primaryKey, historyTable,
						sourcePrimaryKey.getColumns() );
				if ( primaryKey.getColumnSpan() > 0 ) {
					if ( !primaryKey.containsColumn( startingColumn ) ) {
						primaryKey.addColumn( startingColumn );
					}
					historyTable.setPrimaryKey( primaryKey );
				}
			}
		}
	}

	private static void createEntityHistoryPrimaryKey(
			@Nonnull PersistentClass entity,
			@Nonnull Table historyTable,
			@Nonnull Column startingColumn,
			@Nonnull Dialect dialect) {
		final var primaryKey = new PrimaryKey( historyTable );
		addColumnsByName( primaryKey, historyTable, entity.getKey().getColumns() );
		if ( dialect.addPartitionKeyToPrimaryKey() ) {
			for ( var property : entity.getPropertyClosure() ) {
				if ( property.getValue().isPartitionKey() ) {
					addColumnsByName( primaryKey, historyTable, property.getValue().getColumns() );
				}
			}
		}
		if ( primaryKey.getColumnSpan() > 0 ) {
			// A joined subclass table does not contain the version column of the root.
			if ( entity.isVersioned() && !( entity instanceof JoinedSubclass ) ) {
				final var versionProperty = entity.getVersion();
				if ( versionProperty != null ) {
					addColumnsByName( primaryKey, historyTable, versionProperty.getValue().getColumns() );
				}
			}
			else {
				primaryKey.addColumn( startingColumn );
			}
			historyTable.setPrimaryKey( primaryKey );
		}
	}

	private static void addColumnsByName(
			@Nonnull PrimaryKey primaryKey,
			@Nonnull Table table,
			@Nonnull List<Column> columns) {
		for ( var column : columns ) {
			final var historyColumn = table.getColumn( column );
			if ( historyColumn != null
					&& !primaryKey.containsColumn( historyColumn ) ) {
				primaryKey.addColumn( historyColumn );
			}
		}
	}

	private static void addExtraDeclarationsAndOptions(
			Table table,
			Column startingColumn, Column rowEndColumn,
			boolean partitioned,
			String currentPartitionName,
			String historyPartitionName,
			MetadataBuildingContext context) {
		final var dialect = context.getMetadataCollector().getDatabase().getDialect();
		final var strategy = context.getTemporalTableStrategy();
		final var temporalTableSupport = dialect.getTemporalTableSupport();
		final var request = temporalTableDdlRequest(
				table,
				startingColumn,
				rowEndColumn,
				partitioned,
				currentPartitionName,
				historyPartitionName,
				strategy,
				dialect
		);
		((PhysicalTable) table).setExtraDeclarations( temporalTableSupport.getExtraTemporalTableDeclarations( request ) );
		((PhysicalTable) table).setOptions( appendOption( ((PhysicalTable) table).getOptions(),
				temporalTableSupport.getTemporalTableOptions( request ) ) );
	}

	private static void addAuxiliaryObjects(
			Table table,
			Column rowStartColumn,
			Column rowEndColumn,
			boolean partitioned,
			String currentPartitionName,
			String historyPartitionName,
			MetadataBuildingContext context) {
		final var database = context.getMetadataCollector().getDatabase();
		final var dialect = database.getDialect();
		final var request = temporalTableDdlRequest(
				table,
				rowStartColumn,
				rowEndColumn,
				partitioned,
				currentPartitionName,
				historyPartitionName,
				context.getTemporalTableStrategy(),
				dialect
		);
		for ( var descriptor : dialect.getTemporalTableSupport().getTemporalTableAuxiliaryObjects( request ) ) {
			database.addAuxiliaryDatabaseObject( new NamedAuxiliaryDatabaseObject(
					temporalAuxiliaryExportIdentifier( request, descriptor ),
					database.getDefaultNamespace(),
					descriptor.createCommands().toArray( String[]::new ),
					descriptor.dropCommands().toArray( String[]::new ),
					emptySet(),
					descriptor.beforeTables()
			) );
		}
	}

	static String temporalAuxiliaryExportIdentifier(
			TemporalTableDdlRequest request,
			TemporalTableAuxiliaryObject descriptor) {
		return switch ( descriptor.scope() ) {
			case DATABASE -> descriptor.exportIdentifier();
			case TABLE -> request.tableName() + ':' + descriptor.exportIdentifier();
		};
	}

	private static TemporalTableDdlRequest temporalTableDdlRequest(
			Table table,
			Column rowStartColumn,
			Column rowEndColumn,
			boolean partitioned,
			String currentPartitionName,
			String historyPartitionName,
			TemporalTableStrategy strategy,
			Dialect dialect) {
		return new TemporalTableDdlRequest(
				strategy,
				table.getQuotedName( dialect ),
				rowStartColumn.getQuotedName( dialect ),
				rowEndColumn.getQuotedName( dialect ),
				partitioned,
				renderPartitionName( currentPartitionName, dialect ),
				renderPartitionName( historyPartitionName, dialect )
		);
	}

	private static String renderPartitionName(String partitionName, Dialect dialect) {
		return partitionName == null ? null : Identifier.toIdentifier( partitionName ).render( dialect );
	}

	private static Column createTemporalColumn(
			String columnName,
			Table table,
			boolean nullable,
			Integer temporalPrecision,
			MetadataBuildingContext context,
			BindingState bindingState) {
		final var database = context.getMetadataCollector().getDatabase();
		final var basicValue = BasicValue.unregistered( context, table );
		final var column = new Column( setTemporalColumnName( columnName, context.getMetadataCollector().getDatabase(),
				context.getBuildingPlan().getPhysicalNamingStrategy() ) );
		column.setNullable( nullable );
		column.setValue( basicValue );
		basicValue.addColumn( column );
		bindingState.addStateManagementFinalizer(
				new TemporalColumnFinalizer( column, basicValue, temporalPrecision, database, context )
		);
		return column;
	}

	private record TemporalColumnFinalizer(
			Column column,
			BasicValue basicValue,
			Integer temporalPrecision,
			Database database,
			MetadataBuildingContext context) implements StateManagementBindingPhase.Finalizer {
		@Override
		public void finalizeStateManagement() {
			final var changesetIdJavaType = getChangesetIdType( context );
			final boolean asAnyInstant = isStoredAsAnyInstant( context );
			setTemporalColumnType( temporalPrecision, column, database, changesetIdJavaType, asAnyInstant );
			if ( Instant.class.equals( changesetIdJavaType ) && !asAnyInstant ) {
				final var temporalTableSupport = database.getDialect().getTemporalTableSupport();
				final int temporalColumnType = temporalTableSupport.getTemporalColumnType();
				// where the column cannot have the type an Instant is otherwise stored in,
				// the Dialect may name the descriptor which preserves it in this one
				final var preserving = isPreservedInColumnOfItsOwnType( context )
						? temporalTableSupport.getPreservedInstantJdbcTypeForTemporalColumn()
						: null;
				final var resolutionInput = BasicValueResolutionDetails.create(
						basicValue,
						BasicValueSource.stateManagement( changesetIdJavaType )
				);
				resolutionInput.setExplicitJdbcType(
						preserving != null
								? preserving
								: context.getTypeConfiguration().getJdbcTypeRegistry().getDescriptor( temporalColumnType )
				);
				BasicValueResolutionBuilder.applyResolution(
						resolutionInput,
						context.getServiceComponents(),
						MappingResolutionState.from( context )
				);
			}
			else {
				final var details = BasicValueResolutionDetails.create(
						basicValue,
						BasicValueSource.stateManagement( changesetIdJavaType )
				);
				BasicValueResolutionBuilder.applyResolution(
						details,
						context.getServiceComponents(),
						MappingResolutionState.from( context )
				);
			}
		}
	}

	private static void setTemporalColumnType(
			@Nullable Integer temporalPrecision,
			@Nonnull Column column,
			@Nonnull Database database,
			@Nonnull Class<?> changesetIdJavaType,
			boolean asAnyInstant) {
		if ( temporalPrecision != null ) {
			column.setTemporalPrecision( temporalPrecision );
		}
		else if ( Instant.class.equals( changesetIdJavaType ) ) {
			final var temporalTableSupport = database.getDialect().getTemporalTableSupport();
			column.setTemporalPrecision( temporalTableSupport.getTemporalColumnPrecision() );
			if ( !asAnyInstant ) {
				column.setSqlTypeCode( temporalTableSupport.getTemporalColumnType() );
			}
		}
	}

	/// With temporal preservation enabled, a row start or row end which is an
	/// `Instant` is stored as any other `Instant` is, since that is the mapping
	/// established to preserve it, unless the database maintains the column
	/// itself, where the column must have the type the database requires, or
	/// the database does not allow a column of that type in a primary key.
	private static boolean isStoredAsAnyInstant(MetadataBuildingContext context) {
		return context.getTemporalTableStrategy() != TemporalTableStrategy.NATIVE
			&& context.getMetadataCollector().getDatabase().getDialect().getTemporalTableSupport()
					.supportsPreservedInstantAsTemporalColumn()
			&& MetadataBuildingContext.isTemporalPreservationEnabled(
					context.getBootstrapContext().getServiceRegistry() );
	}

	/// Whether, with temporal preservation enabled, the column keeps the type
	/// which the Dialect has for a temporal column although Hibernate
	/// maintains it, because the type an `Instant` is otherwise stored in is
	/// not allowed there.
	private static boolean isPreservedInColumnOfItsOwnType(MetadataBuildingContext context) {
		return context.getTemporalTableStrategy() != TemporalTableStrategy.NATIVE
			&& !context.getMetadataCollector().getDatabase().getDialect().getTemporalTableSupport()
					.supportsPreservedInstantAsTemporalColumn()
			&& MetadataBuildingContext.isTemporalPreservationEnabled(
					context.getBootstrapContext().getServiceRegistry() );
	}

	private static PhysicalName setTemporalColumnName(
			String name,
			Database database,
			PhysicalNamingStrategy physicalNamingStrategy) {
		return PhysicalNamingStrategyHelper.resolve(
				PhysicalNamingStrategyHelper.logicalName( database.toIdentifier( name ) ),
				database.getJdbcEnvironment(), physicalNamingStrategy::toPhysicalColumnName, "column", false );
	}

	private static void addTemporalCheckConstraint(
			Table table,
			Column rowStartColumn,
			Column rowEndColumn,
			MetadataBuildingContext context) {
		final var dialect = context.getMetadataCollector().getDatabase().getDialect();
		if ( dialect.getTemporalTableSupport()
				.createTemporalTableCheckConstraint( context.getTemporalTableStrategy() ) ) {
			final String rowStartName = rowStartColumn.getQuotedName( dialect );
			final String rowEndName = rowEndColumn.getQuotedName( dialect );
			((PhysicalTable) table).addCheck( new CheckConstraint( rowEndName + " is null or " + rowEndName + " > " + rowStartName ) );
		}
	}

	private static void handleTemporalColumnGeneration(
			Column rowStartColumn, Column rowEndColumn,
			MetadataBuildingContext context) {
		if ( context.getTemporalTableStrategy() == NATIVE ) {
			rowStartColumn.setGeneratedAs( "row start" );
			rowEndColumn.setGeneratedAs( "row end" );
		}
	}

	private static String appendOption(String existing, String option) {
		if ( existing == null || existing.isBlank() ) {
			return option;
		}
		if ( option == null || option.isBlank() ) {
			return existing;
		}
		else {
			return existing + " " + option;
		}
	}

	public static TemporalTableStrategy determineTemporalTableStrategy(
			Map<String, Object> configurationSettings) {
		final Object setting = configurationSettings.get( TEMPORAL_TABLE_STRATEGY );
		if ( setting instanceof TemporalTableStrategy temporalTableStrategy ) {
			return temporalTableStrategy;
		}
		else if ( setting instanceof String string ) {
			for ( var strategy : TemporalTableStrategy.values() ) {
				if ( strategy.name().equalsIgnoreCase( string ) ) {
					return strategy;
				}
			}
			return AUTO;
		}
		else {
			return AUTO;
		}
	}
}
