package org.hibernate.tool.schema.internal;

import org.hibernate.Internal;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Exportable;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.schema.spi.ConstraintControlMode;
import org.hibernate.dialect.schema.spi.TruncateMode;
import org.hibernate.engine.jdbc.internal.FormatStyle;
import org.hibernate.engine.jdbc.internal.Formatter;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.Table;
import org.hibernate.tool.schema.internal.exec.GenerationTargetToDatabase;
import org.hibernate.tool.schema.spi.GenerationTarget;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaFilter;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaTruncator;
import org.hibernate.tool.schema.spi.SqlScriptCommandExtractor;
import org.hibernate.tool.schema.spi.TargetDescriptor;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.hibernate.internal.util.collections.CollectionHelper.setOfSize;
import static org.hibernate.tool.schema.internal.Helper.applySqlStrings;
import static org.hibernate.tool.schema.internal.Helper.createSqlStringGenerationContext;
import static org.hibernate.tool.schema.internal.Helper.interpretFormattingEnabled;
import static org.hibernate.tool.schema.internal.SchemaManagementLogging.SCHEMA_LOGGER;

/**
 * Basic implementation of {@link SchemaTruncator}.
 *
 * @author Gavin King
 */
public class SchemaTruncatorImpl extends AbstractSchemaPopulator implements SchemaTruncator {
	private final HibernateSchemaManagementTool tool;
	private final SchemaFilter schemaFilter;

	public SchemaTruncatorImpl(HibernateSchemaManagementTool tool, SchemaFilter truncatorFilter) {
		this.tool = tool;
		schemaFilter = truncatorFilter;
	}

	@Override
	public void doTruncate(
			Metadata metadata,
			ExecutionOptions options,
			ContributableMatcher contributableInclusionFilter,
			TargetDescriptor targetDescriptor) {
		final var configuration = options.getConfigurationValues();
		final var jdbcContext = tool.resolveJdbcContext(configuration);
		final var targets =
				tool.buildGenerationTargets( targetDescriptor, jdbcContext, configuration,
						true ); //we need autocommit on for DB2 at least
		doTruncate( metadata, options, contributableInclusionFilter, jdbcContext.getDialect(), targets );
	}

	@Internal
	public void doTruncate(
			Metadata metadata,
			ExecutionOptions options,
			ContributableMatcher contributableInclusionFilter,
			Dialect dialect,
			GenerationTarget... targets) {
		for ( var target : targets ) {
			target.prepare();
		}

		try {
			performTruncate( metadata, options, contributableInclusionFilter, dialect, targets );
		}
		finally {
			for ( var target : targets ) {
				try {
					target.release();
				}
				catch (Exception e) {
					SCHEMA_LOGGER.problemReleasingGenerationTarget( target, e );
				}
			}
		}
	}

	private void performTruncate(
			Metadata metadata,
			ExecutionOptions options,
			ContributableMatcher contributableInclusionFilter,
			Dialect dialect,
			GenerationTarget... targets) {
		final boolean format = interpretFormattingEnabled( options.getConfigurationValues() );
		final var formatter = format ? FormatStyle.DDL.getFormatter() : FormatStyle.NONE.getFormatter();
		truncateFromMetadata( metadata, options, schemaFilter, contributableInclusionFilter, dialect, formatter, targets );
	}

	private void truncateFromMetadata(
			Metadata metadata,
			ExecutionOptions options,
			SchemaFilter schemaFilter,
			ContributableMatcher contributableInclusionFilter,
			Dialect dialect,
			Formatter formatter,
			GenerationTarget... targets) {
		final var database = metadata.getDatabase();
		final var context = createSqlStringGenerationContext( options, metadata );

		final Set<String> exportIdentifiers = setOfSize( 50 );

		for ( var namespace : database.getNamespaces() ) {
			if ( schemaFilter.includeNamespace( namespace ) ) {
				final List<Table> mappedTables = new ArrayList<>( namespace.getTables().size() );
				for ( var table : namespace.getTables() ) {
					if ( table.isPhysicalTable()
							&& schemaFilter.includeTable( table )
							&& contributableInclusionFilter.matches( table ) ) {
						checkExportIdentifier( table, exportIdentifiers );
						mappedTables.add( table );
					}
				}
				final var tablesToTruncate = selectTablesToTruncate( mappedTables, dialect, context, targets );
				final Set<Table> truncated = new HashSet<>( tablesToTruncate );

				disableConstraints( namespace, metadata, formatter, options, schemaFilter, context,
						contributableInclusionFilter, truncated, targets );
				applySqlStrings( dialect.getTableCleaner().getSqlBeforeStrings(), formatter, options, targets );

				// now it's safe to truncate the tables
				if ( !tablesToTruncate.isEmpty() ) {
					applySqlStrings(
							dialect.getTableCleaner().getSqlTruncateStrings( tablesToTruncate, metadata, context ),
							formatter, options, targets
					);
				}
				// reset sequences back to their initial values,
				// including those of tables which were not truncated
				for ( var table : mappedTables ) {
					for ( var command : table.getResetCommands( context ) ) {
						applySqlStrings( command.initCommands(), formatter, options, targets );
					}
				}

				applySqlStrings( dialect.getTableCleaner().getSqlAfterStrings(), formatter, options, targets );
				enableConstraints( namespace, metadata, formatter, options, schemaFilter, context,
						contributableInclusionFilter, truncated, targets );
			}
		}

		final var commandExtractor = tool.getServiceRegistry().getService( SqlScriptCommandExtractor.class );
		final boolean format = interpretFormattingEnabled( options.getConfigurationValues() );
		applyImportSources( options, commandExtractor, format, dialect, targets );
	}

	/**
	 * Leaves out the tables which hold no rows, when that can be determined
	 * and truncating them would have no other effect.
	 */
	private static List<Table> selectTablesToTruncate(
			List<Table> mappedTables,
			Dialect dialect,
			SqlStringGenerationContext context,
			GenerationTarget... targets) {
		// a multi-table truncate is a single statement, and must name every
		// table which references a truncated table
		if ( dialect.getTableCleaner().truncateMode() != TruncateMode.PER_TABLE
				|| targets.length != 1
				|| !( targets[0] instanceof GenerationTargetToDatabase database ) ) {
			return mappedTables;
		}
		final List<Table> tablesToTruncate = new ArrayList<>( mappedTables.size() );
		for ( var table : mappedTables ) {
			if ( mustTruncate( table, context ) || mayHaveRows( table, context, database ) ) {
				tablesToTruncate.add( table );
			}
		}
		return tablesToTruncate;
	}

	private static boolean mustTruncate(Table table, SqlStringGenerationContext context) {
		// truncation is followed by the init commands of the table
		if ( !table.getInitCommands( context ).isEmpty() ) {
			return true;
		}
		// truncation restarts an identity column on some databases
		for ( var column : table.getColumns() ) {
			if ( column.isIdentity() ) {
				return true;
			}
		}
		return false;
	}

	private static boolean mayHaveRows(
			Table table,
			SqlStringGenerationContext context,
			GenerationTargetToDatabase database) {
		try {
			return database.hasRows( context.format( table.getQualifiedTableName() ) );
		}
		catch (SQLException e) {
			return true;
		}
	}

	private static boolean involves(ForeignKey foreignKey, Set<Table> truncated) {
		final var referencedTable = foreignKey.getReferencedTable();
		return truncated.contains( foreignKey.getTable() )
			|| referencedTable == null
			|| truncated.contains( referencedTable );
	}

	private void disableConstraints(
			Namespace namespace,
			Metadata metadata,
			Formatter formatter,
			ExecutionOptions options,
			SchemaFilter schemaFilter,
			SqlStringGenerationContext context,
			ContributableMatcher contributableInclusionFilter,
			Set<Table> truncated,
			GenerationTarget... targets) {
		final var dialect = metadata.getDatabase().getJdbcEnvironment().getDialect();
		for ( var table : namespace.getTables() ) {
			if ( table.isPhysicalTable()
					&& schemaFilter.includeTable( table )
					&& contributableInclusionFilter.matches( table ) ) {
				for ( var foreignKey : table.getForeignKeyCollection() ) {
					if ( !involves( foreignKey, truncated ) ) {
						continue;
					}
					if ( dialect.getTableCleaner().constraintControlMode() == ConstraintControlMode.PER_CONSTRAINT ) {
						applySqlStrings(
								dialect.getTableCleaner()
										.getSqlDisableConstraintStrings( foreignKey, metadata, context ),
								formatter,
								options,
								targets
						);
					}
					else if ( dialect.getTableCleaner().constraintControlMode() == ConstraintControlMode.NONE
							&& dialect.getTableCleaner().truncateMode() == TruncateMode.PER_TABLE ) {
						applySqlStrings(
								dialect.getForeignKeyExporter()
										.getSqlDropStrings( foreignKey, metadata, context ),
								formatter,
								options,
								targets
						);
					}
				}
			}
		}
	}

	private void enableConstraints(
			Namespace namespace,
			Metadata metadata,
			Formatter formatter,
			ExecutionOptions options,
			SchemaFilter schemaFilter,
			SqlStringGenerationContext context,
			ContributableMatcher contributableInclusionFilter,
			Set<Table> truncated,
			GenerationTarget... targets) {
		final var dialect = metadata.getDatabase().getJdbcEnvironment().getDialect();
		for ( var table : namespace.getTables() ) {
			if ( table.isPhysicalTable()
					&& schemaFilter.includeTable( table )
					&& contributableInclusionFilter.matches( table ) ) {
				for ( var foreignKey : table.getForeignKeyCollection() ) {
					if ( !involves( foreignKey, truncated ) ) {
						continue;
					}
					if ( dialect.getTableCleaner().constraintControlMode() == ConstraintControlMode.PER_CONSTRAINT ) {
						applySqlStrings(
								dialect.getTableCleaner().getSqlEnableConstraintStrings( foreignKey, metadata, context ),
								formatter,
								options,
								targets
						);
					}
					else if ( dialect.getTableCleaner().constraintControlMode() == ConstraintControlMode.NONE
							&& dialect.getTableCleaner().truncateMode() == TruncateMode.PER_TABLE ) {
						applySqlStrings(
								dialect.getForeignKeyExporter().getSqlCreateStrings( foreignKey, metadata, context ),
								formatter,
								options,
								targets
						);
					}
				}
			}
		}
	}

	private static void checkExportIdentifier(Exportable exportable, Set<String> exportIdentifiers) {
		final String exportIdentifier = exportable.getExportIdentifier();
		if ( exportIdentifiers.contains( exportIdentifier ) ) {
			throw new SchemaManagementException( "SQL strings added more than once for: " + exportIdentifier );
		}
		exportIdentifiers.add( exportIdentifier );
	}

	@Override
	ClassLoaderService getClassLoaderService() {
		return tool.getServiceRegistry().getService( ClassLoaderService.class );
	}

}
