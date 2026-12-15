package org.hibernate.tool.schema.internal;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.model.relational.Sequence;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.Table;
import org.hibernate.tool.schema.extract.spi.ColumnInformation;
import org.hibernate.tool.schema.extract.spi.DatabaseInformation;
import org.hibernate.tool.schema.extract.spi.IndexInformation;
import org.hibernate.tool.schema.extract.spi.SequenceInformation;
import org.hibernate.tool.schema.extract.spi.TableInformation;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaFilter;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaValidator;
import org.hibernate.type.descriptor.JdbcTypeNameMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static java.util.Locale.ROOT;
import static org.hibernate.boot.model.naming.Identifier.toIdentifier;
import static org.hibernate.cfg.SchemaToolingSettings.INDEX_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNIQUE_KEY_VALIDATION;
import static org.hibernate.tool.schema.internal.ColumnDefinitions.hasMatchingType;
import static org.hibernate.tool.schema.internal.Helper.buildDatabaseInformation;
import static org.hibernate.tool.schema.internal.SchemaManagementLogging.SCHEMA_LOGGER;

/**
 * Base implementation of {@link SchemaValidator}.
 *
 * @author Steve Ebersole
 */
public abstract class AbstractSchemaValidator implements SchemaValidator {
	protected HibernateSchemaManagementTool tool;
	protected SchemaFilter schemaFilter;

	public AbstractSchemaValidator(
			HibernateSchemaManagementTool tool,
			SchemaFilter validateFilter) {
		this.tool = tool;
		this.schemaFilter = validateFilter == null ? DefaultSchemaFilter.INSTANCE : validateFilter;
	}

	@Override
	public void doValidation(
			Metadata metadata,
			ExecutionOptions options,
			ContributableMatcher contributableInclusionFilter) {
		final var context =
				SqlStringGenerationContextImpl.fromConfigurationMap(
						tool.getServiceRegistry().requireService( JdbcEnvironment.class ),
						metadata.getDatabase(),
						options.getConfigurationValues()
				);
		final var jdbcContext = tool.resolveJdbcContext( options.getConfigurationValues() );
		try ( var isolator = tool.getDdlTransactionIsolator( jdbcContext ) ) {
			final var databaseInformation =
					buildDatabaseInformation( isolator, context, tool );
			try {
				performValidation( metadata, databaseInformation, options, contributableInclusionFilter, jdbcContext.getDialect() );
			}
			finally {
				try {
					databaseInformation.cleanup();
				}
				catch (Exception e) {
					SCHEMA_LOGGER.problemReleasingDatabaseInformation( e );
				}
			}
		}
	}

	public void performValidation(
			Metadata metadata,
			DatabaseInformation databaseInformation,
			ExecutionOptions options,
			ContributableMatcher contributableInclusionFilter,
			Dialect dialect) {
		final var namespaces = metadata.getDatabase().getNamespaces();
		for ( var namespace : namespaces ) {
			if ( schemaFilter.includeNamespace( namespace ) ) {
				validateTables( metadata, databaseInformation, options, contributableInclusionFilter, dialect, namespace );
			}
		}
		for ( var namespace : namespaces ) {
			if ( schemaFilter.includeNamespace( namespace ) ) {
				for ( var sequence : namespace.getSequences() ) {
					if ( schemaFilter.includeSequence( sequence )
							&& contributableInclusionFilter.matches( sequence ) ) {
						validateSequence( sequence,
								databaseInformation.getSequenceInformation( sequence.getName() ) );
					}
				}
			}
		}
	}

	protected abstract void validateTables(
			Metadata metadata,
			DatabaseInformation databaseInformation,
			ExecutionOptions options,
			ContributableMatcher contributableInclusionFilter,
			Dialect dialect, Namespace namespace);

	protected void validateTable(
			Table table,
			TableInformation tableInformation,
			Metadata metadata,
			ExecutionOptions options,
			Dialect dialect) {
		if ( tableInformation == null ) {
			throw new SchemaManagementException(
					String.format(
							"Schema validation: missing table [%s]",
							table.getQualifiedTableName().toString()
					)
			);
		}

		for ( var column : table.getColumns() ) {
			final var existingColumn =
					//QUESTION: should this use metadata.getDatabase().toIdentifier( column.getQuotedName() )
					tableInformation.getColumn( toIdentifier( column.getQuotedName() ) );
			if ( existingColumn == null ) {
				throw new SchemaManagementException(
						String.format(
								"Schema validation: missing column [%s] in table [%s]",
								column.getName(),
								table.getQualifiedTableName()
						)
				);
			}
			validateColumnType( table, column, existingColumn, metadata, dialect );
		}

		validateIndexes( table, tableInformation, metadata, options, dialect );
		validateUniqueKeys( table, tableInformation, metadata, options, dialect );
	}

	protected void validateColumnType(
			Table table,
			Column column,
			ColumnInformation columnInformation,
			Metadata metadata,
			Dialect dialect) {
		if ( !hasMatchingType( column, columnInformation, metadata, dialect ) ) {
			throw new SchemaManagementException(
					String.format(
							"Schema validation: wrong column type encountered in column [%s] in " +
									"table [%s]; found [%s (Types#%s)], but expecting [%s (Types#%s)]",
							column.getName(),
							table.getQualifiedTableName(),
							columnInformation.getTypeName().toLowerCase( ROOT),
							JdbcTypeNameMapper.getTypeName( columnInformation.getTypeCode() ),
							column.getSqlType( metadata ).toLowerCase( ROOT),
							JdbcTypeNameMapper.getTypeName( column.getSqlTypeCode( metadata ) )
					)
			);
		}
	}

	private void validateIndexes(
			Table table,
			TableInformation tableInformation,
			Metadata metadata,
			ExecutionOptions options,
			Dialect dialect) {
		var validationType = ConstraintValidationType.interpret( INDEX_VALIDATION, options.getConfigurationValues() );

		table.getIndexes().forEach((rawName,index) -> {
			assert StringHelper.isNotEmpty( rawName );
			assert Objects.equals( rawName, index.getName() );
			if ( validationType == ConstraintValidationType.NONE ) {
				return;
			}
			else if ( validationType == ConstraintValidationType.NAMED ) {
				if ( rawName.startsWith( "IDX" ) ) {
					// this is not a great check as the user could very well
					// have explicitly chosen a name that starts with this as well,
					// but...
					return;
				}
			}

			var name = metadata.getDatabase().toIdentifier( rawName );
			final IndexInformation indexInformation = tableInformation.getIndex( name );

			if ( indexInformation == null ) {
				throw new SchemaManagementException(
						String.format(
								ROOT,
								"Missing index named `%s` on table `%s`",
								name.render( dialect ),
								tableInformation.getName().render()
						)
				);
			}

			var indicesMatch = true;
			assert index.getSelectables().size() == index.getColumnSpan();
			if ( index.getColumnSpan() != indexInformation.getIndexedColumns().size() ) {
				indicesMatch = false;
			}
			else {
				for ( int i = 0; i < index.getSelectables().size(); i++ ) {
					final Selectable column = index.getSelectables().get( i );
					final ColumnInformation columnInfo = indexInformation.getIndexedColumns().get( i );
					if ( !isIndexedColumn( column, columnInfo, tableInformation ) ) {
						indicesMatch = false;
						break;
					}
				}
			}

			if ( !indicesMatch ) {
				throw new SchemaManagementException(
						String.format(
								ROOT,
								"Index mismatch - `%s` on table `%s`",
								name.render( dialect ),
								tableInformation.getName().render()
						)
				);
			}
		} );
	}

	private void validateUniqueKeys(
			Table table,
			TableInformation tableInformation,
			Metadata metadata,
			ExecutionOptions options,
			Dialect dialect) {
		var validationType = ConstraintValidationType.interpret( UNIQUE_KEY_VALIDATION, options.getConfigurationValues() );

		table.getUniqueKeys().forEach( (rawName, uk) -> {
			assert StringHelper.isNotEmpty( rawName );
			assert Objects.equals( rawName, uk.getName() );
			if ( validationType == ConstraintValidationType.NONE ) {
				return;
			}
			else if ( validationType == ConstraintValidationType.NAMED ) {
				if ( rawName.startsWith( "UK" ) ) {
					// this is not a great check as the user could very well
					// have explicitly chosen a name that starts with this as well,
					// but...
					return;
				}
			}

			final var name = metadata.getDatabase().toIdentifier( rawName );
			final var unknownColumns = unknownColumnNames( table, uk.getColumns() );
			if ( !unknownColumns.isEmpty() ) {
				throw new SchemaManagementException(
						String.format(
								ROOT,
								"Unique-key mismatch - `%s` on table `%s` refers to columns %s, which are not " +
										"columns of the table; @UniqueConstraint(columnNames) must name the " +
										"physical columns",
								name.render( dialect ),
								tableInformation.getName().render(),
								unknownColumns
						)
				);
			}

			// the order of the columns does not affect uniqueness
			assert uk.getColumns().size() == uk.getColumnSpan();
			final var columnNames = sorted( columnNames( uk.getColumns(), tableInformation ) );
			final var namedIndex = tableInformation.getIndex( name );
			if ( !hasBackingIndex( tableInformation, namedIndex, columnNames ) ) {
				throw new SchemaManagementException(
						uniqueKeyMismatch(
								namedIndex,
								columnNames,
								name.render( dialect ),
								tableInformation.getName().render()
						)
				);
			}
		} );
	}

	/**
	 * Whether the table has an index backing a unique key with the given columns.
	 * Since some databases name the index differently than the constraint, any
	 * index of the table is a candidate, whatever its name. But only the index
	 * with the name of the unique key is assumed to be unique when its uniqueness
	 * is unknown: an index matched by its columns alone must be known to be unique.
	 */
	private static boolean hasBackingIndex(
			TableInformation tableInformation,
			IndexInformation namedIndex,
			List<String> columnNames) {
		if ( columnNames.contains( null ) ) {
			// a mapped column is missing from the table
			return false;
		}
		if ( namedIndex != null && backsUniqueKey( namedIndex, columnNames, false ) ) {
			return true;
		}
		for ( var index : tableInformation.getIndexes() ) {
			if ( index != namedIndex && backsUniqueKey( index, columnNames, true ) ) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the index enforces the uniqueness of the given columns, in any order,
	 * over every row of the table.
	 *
	 * @param confirmedUniqueness whether the index must be known to be unique,
	 *                            or is assumed to be unique if this is unknown
	 */
	private static boolean backsUniqueKey(
			IndexInformation index,
			List<String> columnNames,
			boolean confirmedUniqueness) {
		final var unique = index.isUnique();
		return ( confirmedUniqueness ? Boolean.TRUE.equals( unique ) : !Boolean.FALSE.equals( unique ) )
			&& index.getFilterCondition() == null
			&& columnNames.equals( sorted( indexedColumnNames( index ) ) );
	}

	private static String uniqueKeyMismatch(
			IndexInformation namedIndex,
			List<String> columnNames,
			String name,
			String tableName) {
		if ( namedIndex == null ) {
			return String.format( ROOT, "Missing unique constraint named `%s` on table `%s`", name, tableName );
		}
		else if ( !columnNames.equals( sorted( indexedColumnNames( namedIndex ) ) ) ) {
			return String.format( ROOT, "Unique-key mismatch - `%s` on table `%s`", name, tableName );
		}
		else if ( Boolean.FALSE.equals( namedIndex.isUnique() ) ) {
			return String.format( ROOT, "Unique-key mismatch - `%s` on table `%s` is not unique", name, tableName );
		}
		else {
			return String.format( ROOT, "Unique-key mismatch - `%s` on table `%s` is partial", name, tableName );
		}
	}

	private static List<String> indexedColumnNames(IndexInformation index) {
		final var columnNames = new ArrayList<String>();
		for ( var columnInformation : index.getIndexedColumns() ) {
			columnNames.add( columnName( columnInformation ) );
		}
		return columnNames;
	}

	/**
	 * The names of the mapped columns in the database, or {@code null} for a
	 * column missing from the table. A mapped column is resolved like the
	 * columns of the table, as in {@link #isIndexedColumn}.
	 */
	private static List<String> columnNames(List<Column> columns, TableInformation tableInformation) {
		final var columnNames = new ArrayList<String>();
		for ( var column : columns ) {
			columnNames.add( columnName( tableInformation.getColumn( toIdentifier( column.getQuotedName() ) ) ) );
		}
		return columnNames;
	}

	/**
	 * The columns of a unique key which are not columns of its table, for example because
	 * {@code @UniqueConstraint(columnNames)} names a column other than by its physical name.
	 */
	private static List<String> unknownColumnNames(Table table, List<Column> columns) {
		final var unknownColumnNames = new ArrayList<String>();
		for ( var column : columns ) {
			if ( !table.containsColumn( column ) ) {
				unknownColumnNames.add( column.getName() );
			}
		}
		return unknownColumnNames;
	}

	private static String columnName(ColumnInformation columnInformation) {
		return columnInformation == null ? null : columnInformation.getColumnIdentifier().getText();
	}

	private static List<String> sorted(List<String> columnNames) {
		final var sorted = new ArrayList<>( columnNames );
		sorted.sort( Comparator.nullsFirst( Comparator.naturalOrder() ) );
		return sorted;
	}

	/**
	 * Whether the indexed column is the mapped column. The mapped column is
	 * resolved like the columns of the table, so that its name may be case-folded
	 * by the database, unless it is quoted and the table has a column with exactly
	 * that name.
	 */
	private static boolean isIndexedColumn(
			Selectable selectable,
			ColumnInformation indexedColumn,
			TableInformation tableInformation) {
		if ( indexedColumn == null ) {
			return false;
		}
		final String indexedColumnName = indexedColumn.getColumnIdentifier().getText();
		if ( selectable instanceof Column column ) {
			final var mappedColumn = tableInformation.getColumn( toIdentifier( column.getQuotedName() ) );
			return mappedColumn != null
				&& mappedColumn.getColumnIdentifier().getText().equals( indexedColumnName );
		}
		else {
			return selectable.getText().equals( indexedColumnName );
		}
	}

	protected void validateSequence(Sequence sequence, SequenceInformation sequenceInformation) {
		if ( sequenceInformation == null ) {
			throw new SchemaManagementException(
					String.format( "Schema validation: missing sequence [%s]", sequence.getName() )
			);
		}

		final Number incrementValue = sequenceInformation.getIncrementValue();
		if ( incrementValue != null && incrementValue.intValue() > 0
				&& sequence.getIncrementSize() != incrementValue.intValue() ) {
			throw new SchemaManagementException(
					String.format(
							"Schema validation: sequence [%s] defined inconsistent increment-size; found [%s] but expecting [%s]",
							sequence.getName(),
							incrementValue,
							sequence.getIncrementSize()
					)
			);
		}
	}
}
