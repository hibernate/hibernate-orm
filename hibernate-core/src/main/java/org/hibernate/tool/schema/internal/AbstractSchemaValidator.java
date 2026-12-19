package org.hibernate.tool.schema.internal;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.Sequence;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.Index;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.UniqueKey;
import org.hibernate.tool.schema.NullabilityValidation;
import org.hibernate.tool.schema.extract.spi.ColumnInformation;
import org.hibernate.tool.schema.extract.spi.DatabaseInformation;
import org.hibernate.tool.schema.extract.spi.ForeignKeyInformation;
import org.hibernate.tool.schema.extract.spi.IndexInformation;
import org.hibernate.tool.schema.extract.spi.SequenceInformation;
import org.hibernate.tool.schema.extract.spi.TableInformation;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaFilter;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaValidationException;
import org.hibernate.tool.schema.spi.SchemaValidator;
import org.hibernate.type.descriptor.JdbcTypeNameMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static java.util.Locale.ROOT;
import static org.hibernate.boot.model.naming.Identifier.toIdentifier;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;
import static org.hibernate.cfg.SchemaToolingSettings.FOREIGN_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.INDEX_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.LENGTH_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.PRIMARY_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNMAPPED_OBJECT_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNIQUE_KEY_VALIDATION;
import static org.hibernate.tool.schema.internal.ColumnDefinitions.hasMatchingLength;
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

	/**
	 * The problems found by the current validation run, all reported together at its end,
	 * or {@code null} outside a validation run.
	 */
	private List<String> problems;

	/**
	 * The optional checks enabled for the current validation run.
	 */
	private NullabilityValidation nullabilityValidation = NullabilityValidation.NONE;
	private boolean lengthValidation;
	private boolean primaryKeyValidation;
	private ConstraintValidationType foreignKeyValidation = ConstraintValidationType.NONE;
	private boolean unmappedObjectValidation;

	/**
	 * The existing schema being validated, and the tables referenced by mapped foreign
	 * keys, looked up by their mapped names, for the current validation run.
	 */
	private DatabaseInformation databaseInformation;
	private final Map<QualifiedTableName, TableInformation> referencedTables = new HashMap<>();

	/**
	 * Shared by the protected validation methods only while checking a table for
	 * unmapped objects. A database object is accounted for if it matched a mapping
	 * or was the subject of a mismatch diagnostic.
	 */
	private TableValidation tableValidation;

	private static final class TableValidation {
		final Set<IndexInformation> accountedIndexes = Collections.newSetFromMap( new IdentityHashMap<>() );
		final Set<ForeignKeyInformation> accountedForeignKeys = Collections.newSetFromMap( new IdentityHashMap<>() );
		final Set<ForeignKey> checkedForeignKeys = Collections.newSetFromMap( new IdentityHashMap<>() );
	}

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
		final var configurationValues = options.getConfigurationValues();
		nullabilityValidation = NullabilityValidation.interpret( configurationValues );
		lengthValidation = getBoolean( LENGTH_VALIDATION, configurationValues, false );
		primaryKeyValidation = getBoolean( PRIMARY_KEY_VALIDATION, configurationValues, false );
		foreignKeyValidation = ConstraintValidationType.interpret( FOREIGN_KEY_VALIDATION, configurationValues );
		unmappedObjectValidation = getBoolean( UNMAPPED_OBJECT_VALIDATION, configurationValues, false );
		problems = new ArrayList<>();
		this.databaseInformation = databaseInformation;
		try {
			validateNamespaces( metadata, databaseInformation, options, contributableInclusionFilter, dialect );
			if ( !problems.isEmpty() ) {
				throw new SchemaValidationException( problems );
			}
		}
		finally {
			problems = null;
			nullabilityValidation = NullabilityValidation.NONE;
			lengthValidation = false;
			primaryKeyValidation = false;
			foreignKeyValidation = ConstraintValidationType.NONE;
			unmappedObjectValidation = false;
			this.databaseInformation = null;
			referencedTables.clear();
		}
	}

	private void validateNamespaces(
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

	/**
	 * Report a difference between the existing schema and the mapped schema. Validation
	 * continues, and every difference found is reported together once it has finished.
	 *
	 * @throws SchemaManagementException if called outside a validation run, for example
	 * by a subclass validating a single table
	 */
	protected void reportProblem(String message) {
		if ( problems == null ) {
			throw new SchemaManagementException( message );
		}
		problems.add( message );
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
			reportProblem(
					String.format(
							"Schema validation: missing table [%s]",
							table.getQualifiedTableName().toString()
					)
			);
			return;
		}

		for ( var column : table.getColumns() ) {
			final var existingColumn =
					//QUESTION: should this use metadata.getDatabase().toIdentifier( column.getQuotedName() )
					tableInformation.getColumn( toIdentifier( column.getQuotedName() ) );
			if ( existingColumn == null ) {
				reportProblem(
						String.format(
								"Schema validation: missing column [%s] in table [%s]",
								column.getName(),
								table.getQualifiedTableName()
						)
				);
			}
			else {
				validateColumnType( table, column, existingColumn, metadata, dialect );
				if ( lengthValidation ) {
					validateColumnLength( table, column, existingColumn, metadata, dialect );
				}
				// a view does not declare the nullability of its columns
				if ( nullabilityValidation != NullabilityValidation.NONE && isPhysicalTable( table, tableInformation ) ) {
					validateColumnNullability( table, column, existingColumn );
				}
			}
		}

		tableValidation = unmappedObjectValidation ? new TableValidation() : null;
		try {
			validateConstraints( table, tableInformation, metadata, options, dialect );
		}
		finally {
			tableValidation = null;
		}
	}

	private void validateConstraints(
			Table table,
			TableInformation tableInformation,
			Metadata metadata,
			ExecutionOptions options,
			Dialect dialect
	) {
		final boolean physicalTable = isPhysicalTable( table, tableInformation );
		if ( physicalTable ) {
			if ( primaryKeyValidation ) {
				validatePrimaryKey( table, tableInformation );
			}
			if ( foreignKeyValidation != ConstraintValidationType.NONE ) {
				validateForeignKeys( table, tableInformation, dialect );
			}
		}
		validateIndexes( table, tableInformation, metadata, options, dialect );
		validateUniqueKeys( table, tableInformation, metadata, options, dialect );
		if ( unmappedObjectValidation ) {
			validateUnexpectedColumns( table, tableInformation );
			validateUnexpectedIndexes( table, tableInformation, metadata, options );
			// a view has no foreign keys, and some drivers fail to look them up, as on Sybase
			if ( physicalTable ) {
				validateUnexpectedForeignKeys( table, tableInformation, dialect );
			}
		}
	}

	protected void validateColumnType(
			Table table,
			Column column,
			ColumnInformation columnInformation,
			Metadata metadata,
			Dialect dialect) {
		if ( !hasMatchingType( column, columnInformation, metadata, dialect ) ) {
			reportProblem(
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

	protected void validateColumnLength(
			Table table,
			Column column,
			ColumnInformation columnInformation,
			Metadata metadata,
			Dialect dialect) {
		if ( hasMatchingType( column, columnInformation, metadata, dialect )
				&& !hasMatchingLength( column, columnInformation, metadata, dialect ) ) {
			reportProblem(
					String.format(
							"Schema validation: wrong column size encountered in column [%s] in " +
									"table [%s]; found [%s(%s,%s)], but expecting [%s]",
							column.getName(),
							table.getQualifiedTableName(),
							String.valueOf( columnInformation.getTypeName() ).toLowerCase( ROOT ),
							columnInformation.getColumnSize(),
							columnInformation.getDecimalDigits(),
							column.getSqlType( metadata ).toLowerCase( ROOT )
					)
			);
		}
	}

	protected void validateColumnNullability(
			Table table,
			Column column,
			ColumnInformation columnInformation) {
		final Boolean existingNullable = columnInformation.getNullable();
		if ( existingNullable != null && existingNullable != column.isNullable()
				&& ( column.isNullable()
						? nullabilityValidation.validatesDatabaseConstraints()
						: nullabilityValidation.validatesMappingConstraints() ) ) {
			reportProblem(
					String.format(
							"Schema validation: wrong nullability encountered in column [%s] in " +
									"table [%s]; found [%s], but expecting [%s]",
							column.getName(),
							table.getQualifiedTableName(),
							existingNullable ? "null" : "not null",
							column.isNullable() ? "null" : "not null"
					)
			);
		}
	}

	protected void validatePrimaryKey(Table table, TableInformation tableInformation) {
		final var primaryKey = table.getPrimaryKey();
		if ( primaryKey == null || primaryKey.getColumns().isEmpty() ) {
			return;
		}
		final var mappedColumns = primaryKey.getColumns().stream().map( Column::getName ).toList();
		final var existingPrimaryKey = tableInformation.getPrimaryKey();
		if ( existingPrimaryKey == null ) {
			reportProblem(
					String.format(
							"Schema validation: missing primary key on columns %s in table [%s]",
							mappedColumns,
							table.getQualifiedTableName()
					)
			);
			return;
		}
		final var existingColumns = new ArrayList<String>();
		for ( var columnInformation : existingPrimaryKey.getColumns() ) {
			existingColumns.add( columnName( columnInformation ) );
		}
		// the mapped columns are resolved like the columns of the table, so that
		// distinct quoted columns differing only in case are not conflated
		final var expectedColumns = sorted( columnNames( primaryKey.getColumns(), tableInformation ) );
		if ( expectedColumns.contains( null ) || !expectedColumns.equals( sorted( existingColumns ) ) ) {
			reportProblem(
					String.format(
							"Schema validation: primary key mismatch in table [%s]; found columns %s, " +
									"but expecting %s",
							table.getQualifiedTableName(),
							existingColumns,
							mappedColumns
					)
			);
		}
	}

	/**
	 * Whether the table is a table in the database, and not a view mapped as an entity,
	 * which has no primary key or foreign keys of its own.
	 */
	private static boolean isPhysicalTable(Table table, TableInformation tableInformation) {
		return !table.isView() && tableInformation.isPhysicalTable();
	}

	protected void validateForeignKeys(Table table, TableInformation tableInformation, Dialect dialect) {
		if ( !dialect.getForeignKeySupport().supportsAlterTableConstraints() ) {
			return;
		}
		for ( var foreignKey : table.getForeignKeyCollection() ) {
			if ( isForeignKeyValidated( foreignKey )
					&& isPhysicalForeignKey( foreignKey )
					&& !matchForeignKey( foreignKey, tableInformation, tableValidation ) ) {
				final var namedForeignKey = foreignKey.getName() == null
						? null
						: tableInformation.getForeignKey( toIdentifier( foreignKey.getName() ) );
				if ( namedForeignKey == null ) {
					reportProblem(
							String.format(
									"Schema validation: missing foreign key [%s] on columns %s in table [%s] " +
											"referencing table [%s]",
									foreignKey.getName(),
									foreignKey.getColumns().stream().map( Column::getName ).toList(),
									table.getQualifiedTableName(),
									foreignKey.getReferencedTable().getQualifiedTableName()
							)
					);
				}
				else {
					if ( tableValidation != null ) {
						tableValidation.accountedForeignKeys.add( namedForeignKey );
					}
					reportProblem(
							String.format(
									"Schema validation: wrong definition of foreign key [%s] in table [%s]; " +
											"found %s, but expecting %s",
									foreignKey.getName(),
									table.getQualifiedTableName(),
									describe( namedForeignKey, tableInformation ),
									describe( foreignKey )
							)
					);
				}
			}
		}
	}

	/**
	 * Whether foreign key validation is enabled for the mapped foreign key: with
	 * {@link ConstraintValidationType#NAMED}, only for one with an explicit name.
	 */
	private boolean isForeignKeyValidated(ForeignKey foreignKey) {
		return switch ( foreignKeyValidation ) {
			case NONE -> false;
			case NAMED -> foreignKey.isNameExplicit();
			case ALL -> true;
		};
	}

	/**
	 * Whether a mapped foreign key is expected to exist in the database: a view, which
	 * has no foreign keys, can neither reference another table nor be referenced.
	 */
	private boolean isPhysicalForeignKey(ForeignKey foreignKey) {
		if ( !foreignKey.isPhysicalConstraint()
				|| !foreignKey.isCreationEnabled()
				|| foreignKey.getColumns().isEmpty() ) {
			return false;
		}
		final var referencedTable = foreignKey.getReferencedTable();
		if ( referencedTable.isView() ) {
			return false;
		}
		final var referencedTableInformation = referencedTableInformation( foreignKey );
		return referencedTableInformation == null || referencedTableInformation.isPhysicalTable();
	}

	/**
	 * Match foreign keys regardless of constraint name. Each source column must
	 * reference the same target column in the same catalog, schema, and table.
	 * Resolve mapped columns through their table metadata and compare the exact
	 * database names to distinguish quoted columns that differ only in case.
	 * When checking for unmapped objects, retain every matching foreign key.
	 */
	private boolean matchForeignKey(
			ForeignKey foreignKey,
			TableInformation tableInformation,
			TableValidation validation
	) {
		if ( validation != null ) {
			validation.checkedForeignKeys.add( foreignKey );
		}
		final var target = referencedTableInformation( foreignKey );
		if ( target == null ) {
			return false;
		}
		final var references = resolvedColumnReferences( foreignKey, tableInformation, target );
		if ( references == null ) {
			return false;
		}
		final var expected = new HashSet<>( references );
		boolean matched = false;
		for ( var existing : tableInformation.getForeignKeys() ) {
			if ( matches( existing, target.getName(), expected, references.size() ) ) {
				if ( validation == null ) {
					return true;
				}
				validation.accountedForeignKeys.add( existing );
				matched = true;
			}
		}
		return matched;
	}

	private static boolean matches(
			ForeignKeyInformation foreignKey,
			QualifiedTableName target,
			Set<ColumnReference> expected,
			int columnCount
	) {
		final var references = new HashSet<ColumnReference>();
		int count = 0;
		for ( var mapping : foreignKey.getColumnReferenceMappings() ) {
			final var sourceColumn = mapping.getReferencingColumnMetadata();
			final var targetColumn = mapping.getReferencedColumnMetadata();
			if ( sourceColumn == null || targetColumn == null
					|| !target.equals( targetColumn.getContainingTableInformation().getName() ) ) {
				return false;
			}
			references.add( new ColumnReference( columnName( sourceColumn ), columnName( targetColumn ) ) );
			count++;
		}
		return count == columnCount && references.equals( expected );
	}

	/**
	 * A column of a foreign key, and the column it references.
	 */
	private record ColumnReference(String referencingColumn, String referencedColumn) {
		@Override
		public String toString() {
			return referencingColumn + " -> " + referencedColumn;
		}
	}

	/**
	 * The columns of a mapped foreign key, each paired with the column it references,
	 * by their names in the database, or {@code null} if a column is missing.
	 */
	private static List<ColumnReference> resolvedColumnReferences(
			ForeignKey foreignKey,
			TableInformation tableInformation,
			TableInformation referencedTableInformation) {
		final var columns = foreignKey.getColumns();
		final var referencedColumns = referencedColumns( foreignKey );
		if ( columns.size() != referencedColumns.size() ) {
			return null;
		}
		final var references = new ArrayList<ColumnReference>( columns.size() );
		for ( int i = 0; i < columns.size(); i++ ) {
			final var referencingColumn = mappedColumnName( columns.get( i ), tableInformation );
			final var referencedColumn = mappedColumnName( referencedColumns.get( i ), referencedTableInformation );
			if ( referencingColumn == null || referencedColumn == null ) {
				return null;
			}
			references.add( new ColumnReference( referencingColumn, referencedColumn ) );
		}
		return references;
	}

	/**
	 * The columns of a mapped foreign key, each paired with the column it references,
	 * by their mapped names.
	 */
	private static List<ColumnReference> columnReferences(ForeignKey foreignKey) {
		final var columns = foreignKey.getColumns();
		final var referencedColumns = referencedColumns( foreignKey );
		final var references = new ArrayList<ColumnReference>( columns.size() );
		for ( int i = 0; i < columns.size(); i++ ) {
			references.add( new ColumnReference(
					columns.get( i ).getName(),
					i < referencedColumns.size() ? referencedColumns.get( i ).getName() : null
			) );
		}
		return references;
	}

	private static List<Column> referencedColumns(ForeignKey foreignKey) {
		if ( !foreignKey.isReferenceToPrimaryKey() ) {
			return foreignKey.getReferencedColumns();
		}
		final var referencedPrimaryKey = foreignKey.getReferencedTable().getPrimaryKey();
		return referencedPrimaryKey == null ? List.of() : referencedPrimaryKey.getColumns();
	}

	/**
	 * The existing table referenced by a mapped foreign key, looked up by its mapped name,
	 * so that the default catalog and schema apply, or {@code null} if it does not exist.
	 */
	private TableInformation referencedTableInformation(ForeignKey foreignKey) {
		final var name = foreignKey.getReferencedTable().getQualifiedTableName();
		if ( !referencedTables.containsKey( name ) ) {
			referencedTables.put( name, databaseInformation.getTableInformation( name ) );
		}
		return referencedTables.get( name );
	}

	private static String describe(ForeignKey foreignKey) {
		return String.format(
				"columns %s referencing table [%s]",
				columnReferences( foreignKey ),
				foreignKey.getReferencedTable().getQualifiedTableName()
		);
	}

	private static String describe(ForeignKeyInformation foreignKeyInformation, TableInformation tableInformation) {
		final var references = new ArrayList<ColumnReference>();
		String referencedTable = null;
		for ( var mapping : foreignKeyInformation.getColumnReferenceMappings() ) {
			final var referencedColumn = mapping.getReferencedColumnMetadata();
			references.add( new ColumnReference(
					mapping.getReferencingColumnMetadata().getColumnIdentifier().getText(),
					referencedColumn.getColumnIdentifier().getText()
			) );
			referencedTable = referencedTableName(
					referencedColumn.getContainingTableInformation().getName(),
					tableInformation.getName()
			);
		}
		return String.format( "columns %s referencing table [%s]", references, referencedTable );
	}

	/**
	 * Report columns which exist in the database table, but are not mapped.
	 */
	protected void validateUnexpectedColumns(Table table, TableInformation tableInformation) {
		final var mappedColumns = Collections.newSetFromMap( new IdentityHashMap<ColumnInformation, Boolean>() );
		for ( var column : table.getColumns() ) {
			final var existingColumn = tableInformation.getColumn( toIdentifier( column.getQuotedName() ) );
			if ( existingColumn != null ) {
				mappedColumns.add( existingColumn );
			}
		}
		for ( var existingColumn : tableInformation.getColumns() ) {
			if ( !mappedColumns.contains( existingColumn ) ) {
				reportProblem(
						String.format(
								"Schema validation: unexpected column [%s] in table [%s]",
								existingColumn.getColumnIdentifier().getText(),
								table.getQualifiedTableName()
						)
				);
			}
		}
	}

	/**
	 * Report indexes and unique constraints which exist in the database table, but are
	 * not mapped. Skip objects already matched or reported and allow indexes created
	 * implicitly for mapped constraints. For an expression index, use the name to
	 * locate a candidate and compare its definition with {@link #compareIndex}.
	 */
	protected void validateUnexpectedIndexes(
			Table table,
			TableInformation tableInformation,
			Metadata metadata,
			ExecutionOptions options) {
		final var validation = tableValidation == null ? new TableValidation() : tableValidation;
		// implicitly created indexes may list the mapped columns in a different order
		final var uniqueColumnSets = new HashSet<List<String>>();
		final var mappedColumnSets = new HashSet<List<String>>();
		for ( var index : table.getIndexes().values() ) {
			if ( index.getSelectables().stream().anyMatch( Selectable::isFormula ) ) {
				// check the named index if validation of the mapped index skipped it
				final var named = tableInformation.getIndex( metadata.getDatabase().toIdentifier( index.getName() ) );
				if ( named != null && !validation.accountedIndexes.contains( named )
						&& compareIndex( index, named, tableInformation, true ) == IndexMatch.MATCH ) {
					validation.accountedIndexes.add( named );
				}
			}
			else {
				final var columns = columnNames( index.getSelectables(), tableInformation );
				final var columnSets = index.isUnique() ? uniqueColumnSets : mappedColumnSets;
				columnSets.add( sorted( columns ) );
			}
		}
		for ( var uniqueKey : table.getUniqueKeys().values() ) {
			uniqueColumnSets.add( sorted( columnNames( uniqueKey.getColumns(), tableInformation ) ) );
		}
		for ( var column : table.getColumns() ) {
			// single-column unique keys are not added to the table as UniqueKeys
			if ( column.isUnique() ) {
				uniqueColumnSets.add( columnNames( List.of( column ), tableInformation ) );
			}
		}
		final var primaryKey = table.getPrimaryKey();
		if ( primaryKey != null ) {
			uniqueColumnSets.add( sorted( columnNames( primaryKey.getColumns(), tableInformation ) ) );
		}
		for ( var foreignKey : table.getForeignKeyCollection() ) {
			mappedColumnSets.add( sorted( columnNames( foreignKey.getColumns(), tableInformation ) ) );
		}
		mappedColumnSets.addAll( uniqueColumnSets );

		for ( var existingIndex : tableInformation.getIndexes() ) {
			if ( !validation.accountedIndexes.contains( existingIndex ) ) {
				final var existingColumns = indexedColumnNames( existingIndex );
				final var sortedColumns = sorted( existingColumns );
				if ( existingColumns.contains( null ) ) {
					// the JDBC metadata of an index on an expression names no column for the
					// expression, so its columns cannot be compared with those of a mapped object
					reportProblem(
							String.format(
									"Schema validation: unexpected expression index [%s] in table [%s]",
									existingIndex.getIndexIdentifier().getText(),
									table.getQualifiedTableName()
							)
					);
				}
				else if ( !mappedColumnSets.contains( sortedColumns ) ) {
					reportProblem(
							String.format(
									"Schema validation: unexpected index [%s] on columns %s in table [%s]",
									existingIndex.getIndexIdentifier().getText(),
									existingColumns,
									table.getQualifiedTableName()
							)
					);
				}
				else if ( Boolean.TRUE.equals( existingIndex.isUnique() )
						&& !uniqueColumnSets.contains( sortedColumns ) ) {
					reportProblem(
							String.format(
									"Schema validation: unexpected unique index [%s] on columns %s in table [%s]",
									existingIndex.getIndexIdentifier().getText(),
									existingColumns,
									table.getQualifiedTableName()
							)
					);
				}
			}
		}
	}

	/**
	 * Report foreign keys which exist in the database table, but are not mapped.
	 */
	protected void validateUnexpectedForeignKeys(Table table, TableInformation tableInformation, Dialect dialect) {
		if ( !dialect.getForeignKeySupport().supportsAlterTableConstraints() ) {
			return;
		}
		final var validation = tableValidation == null ? new TableValidation() : tableValidation;
		// foreign keys excluded by "none" or "named" can still explain an existing constraint
		for ( var foreignKey : table.getForeignKeyCollection() ) {
			if ( !validation.checkedForeignKeys.contains( foreignKey ) && isPhysicalForeignKey( foreignKey ) ) {
				matchForeignKey( foreignKey, tableInformation, validation );
			}
		}
		for ( var existingForeignKey : tableInformation.getForeignKeys() ) {
			if ( !validation.accountedForeignKeys.contains( existingForeignKey ) ) {
				final var existingColumns = new ArrayList<String>();
				String referencedTable = null;
				for ( var mapping : existingForeignKey.getColumnReferenceMappings() ) {
					existingColumns.add( mapping.getReferencingColumnMetadata().getColumnIdentifier().getText() );
					referencedTable = referencedTableName(
							mapping.getReferencedColumnMetadata().getContainingTableInformation().getName(),
							tableInformation.getName()
					);
				}
				final var identifier = existingForeignKey.getForeignKeyIdentifier();
				reportProblem(
						String.format(
								"Schema validation: unexpected foreign key [%s] on columns %s in table [%s] " +
										"referencing table [%s]",
								identifier == null ? "<unnamed>" : identifier.getText(),
								existingColumns,
								table.getQualifiedTableName(),
								referencedTable
						)
				);
			}
		}
	}

	/**
	 * The name of a table referenced by an existing foreign key, qualified only if it is
	 * in another catalog or schema than the referencing table. The names read from the
	 * database are always qualified, unlike the names of mapped tables in other messages.
	 */
	private static String referencedTableName(QualifiedTableName referenced, QualifiedTableName referencing) {
		return Objects.equals( referenced.getCatalogName(), referencing.getCatalogName() )
				&& Objects.equals( referenced.getSchemaName(), referencing.getSchemaName() )
				? referenced.getTableName().render()
				: referenced.render();
	}

	/**
	 * Find an index backing a unique key with the given columns.
	 * Since some databases name the index differently than the constraint, any
	 * index of the table is a candidate, whatever its name. But only the index
	 * with the name of the unique key is assumed to be unique when its uniqueness
	 * is unknown: an index matched by its columns alone must be known to be unique.
	 */
	private static IndexInformation findBackingIndex(
			TableInformation tableInformation,
			IndexInformation namedIndex,
			List<String> columnNames
	) {
		if ( columnNames.contains( null ) ) {
			// a mapped column is missing from the table
			return null;
		}
		if ( namedIndex != null && backsUniqueKey( namedIndex, columnNames, false ) ) {
			return namedIndex;
		}
		for ( var index : tableInformation.getIndexes() ) {
			if ( index != namedIndex && backsUniqueKey( index, columnNames, true ) ) {
				return index;
			}
		}
		return null;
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
	 * Resolve mapped columns through table metadata to preserve the database's
	 * folding and quoting rules. A missing column has no database name.
	 */
	private static String mappedColumnName(Selectable selectable, TableInformation tableInformation) {
		return selectable instanceof Column column
				? columnName( tableInformation.getColumn( toIdentifier( column.getQuotedName() ) ) )
				: selectable.getText();
	}

	private static List<String> columnNames(
			List<? extends Selectable> columns,
			TableInformation tableInformation
	) {
		final var names = new ArrayList<String>( columns.size() );
		for ( var column : columns ) {
			names.add( mappedColumnName( column, tableInformation ) );
		}
		return names;
	}

	private static String columnName(ColumnInformation columnInformation) {
		return columnInformation == null ? null : columnInformation.getColumnIdentifier().getText();
	}

	private enum IndexMatch {
		MATCH, DIFFERENT_COLUMNS, DIFFERENT_UNIQUENESS
	}

	/**
	 * Compare columns in index order and check uniqueness when known. When checking
	 * for unmapped indexes, a missing JDBC column name may stand for an expression
	 * at the same position in the mapping. This cannot verify the expression itself.
	 */
	private static IndexMatch compareIndex(
			Index index,
			IndexInformation existing,
			TableInformation tableInformation,
			boolean allowUnknownExpressions
	) {
		final var selectables = index.getSelectables();
		final var columns = existing.getIndexedColumns();
		if ( selectables.size() != columns.size() ) {
			return IndexMatch.DIFFERENT_COLUMNS;
		}
		for ( int i = 0; i < selectables.size(); i++ ) {
			final var selectable = selectables.get( i );
			final var column = columns.get( i );
			if ( allowUnknownExpressions && selectable.isFormula() && column == null ) {
				continue;
			}
			if ( column == null
					|| !columnName( column ).equals( mappedColumnName( selectable, tableInformation ) ) ) {
				return IndexMatch.DIFFERENT_COLUMNS;
			}
		}
		final var unique = existing.isUnique();
		if ( unique != null && unique != index.isUnique() ) {
			return IndexMatch.DIFFERENT_UNIQUENESS;
		}
		return IndexMatch.MATCH;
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

	private static List<String> sorted(List<String> columnNames) {
		final var sorted = new ArrayList<>( columnNames );
		sorted.sort( Comparator.nullsFirst( Comparator.naturalOrder() ) );
		return sorted;
	}

	private ConstraintValidationType constraintValidationType(String settingName, ExecutionOptions options) {
		return ConstraintValidationType.interpret( settingName, options.getConfigurationValues() );
	}

	private void validateIndexes(
			Table table,
			TableInformation tableInformation,
			Metadata metadata,
			ExecutionOptions options,
			Dialect dialect) {
		var validationType = constraintValidationType( INDEX_VALIDATION, options );

		table.getIndexes().forEach((rawName,index) -> {
			assert StringHelper.isNotEmpty( rawName );
			assert Objects.equals( rawName, index.getName() );
			if ( validationType == ConstraintValidationType.NONE ) {
				return;
			}
			else if ( validationType == ConstraintValidationType.NAMED && !index.isNameExplicit() ) {
				return;
			}

			var name = metadata.getDatabase().toIdentifier( rawName );
			final IndexInformation indexInformation = tableInformation.getIndex( name );

			if ( indexInformation == null ) {
				reportProblem(
						String.format(
								ROOT,
								"Missing index named `%s` on table `%s`",
								name.render( dialect ),
								tableInformation.getName().render()
						)
				);
				return;
			}

			final var match = compareIndex( index, indexInformation, tableInformation, false );
			if ( match == IndexMatch.DIFFERENT_COLUMNS ) {
				reportProblem(
						String.format(
								ROOT,
								"Index mismatch - `%s` on table `%s`",
								name.render( dialect ),
								tableInformation.getName().render()
						)
				);
			}
			// report extra uniqueness only when checking for unmapped objects
			else if ( match == IndexMatch.DIFFERENT_UNIQUENESS && ( index.isUnique() || unmappedObjectValidation ) ) {
				reportProblem(
						String.format(
								ROOT,
								"Index mismatch - `%s` on table `%s` is %s, but expecting %s",
								name.render( dialect ),
								tableInformation.getName().render(),
								index.isUnique() ? "not unique" : "unique",
								index.isUnique() ? "unique" : "not unique"
						)
				);
			}
			accountForIndex( indexInformation );
		} );
	}

	private void accountForIndex(IndexInformation index) {
		if ( tableValidation != null && index != null ) {
			tableValidation.accountedIndexes.add( index );
		}
	}

	private void validateUniqueKeys(
			Table table,
			TableInformation tableInformation,
			Metadata metadata,
			ExecutionOptions options,
			Dialect dialect) {
		var validationType = constraintValidationType( UNIQUE_KEY_VALIDATION, options );
		// renders the DDL schema migration would execute to add a missing unique key
		final var database = metadata.getDatabase();
		final var migrationContext = SqlStringGenerationContextImpl.fromConfigurationMapForMigration(
				database.getJdbcEnvironment(),
				database,
				options.getConfigurationValues()
		);

		table.getUniqueKeys().forEach( (rawName, uk) -> {
			assert StringHelper.isNotEmpty( rawName );
			assert Objects.equals( rawName, uk.getName() );
			if ( validationType == ConstraintValidationType.NONE ) {
				return;
			}
			else if ( validationType == ConstraintValidationType.NAMED && !uk.isNameExplicit() ) {
				return;
			}

			final var name = metadata.getDatabase().toIdentifier( rawName );
			final var unknownColumns = unknownColumnNames( table, uk.getColumns() );
			if ( !unknownColumns.isEmpty() ) {
				// a mapping error leaves any same-named database index unaccounted for
				reportProblem(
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
				return;
			}
			if ( !isCreatedByDialect( uk, metadata, dialect, migrationContext ) ) {
				return;
			}

			// the order of the columns does not affect uniqueness
			assert uk.getColumns().size() == uk.getColumnSpan();
			final var columnNames = sorted( columnNames( uk.getColumns(), tableInformation ) );
			final var namedIndex = tableInformation.getIndex( name );
			final var backingIndex = findBackingIndex( tableInformation, namedIndex, columnNames );
			if ( backingIndex != null ) {
				accountForIndex( backingIndex );
			}
			else {
				accountForIndex( namedIndex );
				reportProblem(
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
	 * Whether the dialect creates the unique key at all: a dialect which cannot provide
	 * Hibernate's semantics for {@code null} values may skip a unique key on a nullable
	 * column, as Sybase does.
	 */
	private static boolean isCreatedByDialect(
			UniqueKey uniqueKey,
			Metadata metadata,
			Dialect dialect,
			SqlStringGenerationContext migrationContext
	) {
		return !dialect.getUniqueDelegate()
				.getAlterTableToAddUniqueKeyCommand( uniqueKey, metadata, migrationContext )
				.isEmpty();
	}

	protected void validateSequence(Sequence sequence, SequenceInformation sequenceInformation) {
		if ( sequenceInformation == null ) {
			reportProblem(
					String.format( "Schema validation: missing sequence [%s]", sequence.getName() )
			);
			return;
		}

		final Number incrementValue = sequenceInformation.getIncrementValue();
		if ( incrementValue != null && incrementValue.intValue() > 0
				&& sequence.getIncrementSize() != incrementValue.intValue() ) {
			reportProblem(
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
