package org.hibernate.dialect.temptable.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

import jakarta.annotation.Nullable;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.Exportable;
import org.hibernate.boot.model.relational.QualifiedNameParser;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.dialect.temptable.spi.TemporaryTableDescriptor;
import org.hibernate.dialect.temptable.spi.TemporaryTableKind;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.generator.Generator;
import org.hibernate.generator.OnExecutionGenerator;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Contributable;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.SingleTableSubclass;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.mapping.Association;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.AttributeMappingsList;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityDiscriminatorMapping;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;

import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;
import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.isPartOfId;


/**
 * @author Steve Ebersole
 * @author Christian Beikov
 */
public class TemporaryTable implements TemporaryTableDescriptor, Exportable, Contributable {

	public static final String ID_TABLE_PREFIX = "HT_";
	public static final String ENTITY_TABLE_PREFIX = "HTE_";
	public static final String DEFAULT_ALIAS = "temptable_";
	public static final String ENTITY_TABLE_IDENTITY_COLUMN = "HTE_IDENTITY";
	public static final String ENTITY_ROW_NUMBER_COLUMN = "rn_";
	public static final String CHANGE_LOG_PREFIX = "HTC_";

	private final String contributor;
	private final String qualifiedTableName;
	private final TemporaryTableKind temporaryTableKind;

	private final TemporaryTableSessionUidColumn sessionUidColumn;
	private @Nullable TemporaryTableColumn changeColumn;
	private @Nullable TemporaryTableColumn transactionUidColumn;
	private final List<TemporaryTableColumn> columns;
	private final List<TemporaryTableColumn> columnsForExport;
	private final List<TemporaryTableColumn> primaryKeyColumns;
	private final Map<String, TemporaryTableColumn> optionalTableKeys = new LinkedHashMap<>();

	private final Dialect dialect;

	private TemporaryTable(
			PersistentClass persistentClass,
			Function<String, String> temporaryTableNameAdjuster,
			TemporaryTableKind temporaryTableKind,
			Dialect dialect,
			RuntimeModelCreationContext creationContext,
			Function<TemporaryTable, List<TemporaryTableColumn>> columnInitializer) {
		this(
				persistentClass,
				temporaryTableNameAdjuster,
				temporaryTableKind,
				temporaryTableKind == TemporaryTableKind.PERSISTENT,
				dialect,
				creationContext,
				columnInitializer
		);
	}

	private TemporaryTable(
			PersistentClass persistentClass,
			Function<String, String> temporaryTableNameAdjuster,
			TemporaryTableKind temporaryTableKind,
			boolean hasSessionUidColumn,
			Dialect dialect,
			RuntimeModelCreationContext creationContext,
			Function<TemporaryTable, List<TemporaryTableColumn>> columnInitializer) {
		this.contributor = persistentClass.getContributor();
		final Identifier tableNameIdentifier;
		if ( persistentClass instanceof SingleTableSubclass ) {
			// In this case, the descriptor is a subclass of a single table inheritance.
			// To avoid name collisions, we suffix the table name with the subclass number
			tableNameIdentifier = new Identifier(
					new Identifier( persistentClass.getTable().getName(), persistentClass.getTable().isQuoted() ).getText() + persistentClass.getSubclassId(),
					new Identifier( persistentClass.getTable().getName(), persistentClass.getTable().isQuoted() ).isQuoted()
			);
		}
		else {
			tableNameIdentifier = new Identifier( persistentClass.getTable().getName(), persistentClass.getTable().isQuoted() );
		}
		// Have to parse the adjusted name, since it could be prepended by a schema
		final QualifiedNameParser.NameParts nameParts = QualifiedNameParser.INSTANCE
				.parse( temporaryTableNameAdjuster.apply( tableNameIdentifier.getText() ) );
		final Identifier catalogIdentifier = nameParts.getCatalogName() != null ? nameParts.getCatalogName()
				: Identifier.toIdentifier( persistentClass.getTable().getCatalog(), persistentClass.getTable().isCatalogQuoted() );
		final Identifier schemaIdentifier = nameParts.getSchemaName() != null ? nameParts.getSchemaName()
				: Identifier.toIdentifier( persistentClass.getTable().getSchema(), persistentClass.getTable().isSchemaQuoted() );
		final String adjustedName = nameParts.getObjectName().getText();
		final Identifier temporaryTableNameIdentifier = new Identifier(
				adjustedName.substring( 0, Math.min( dialect.getIdentifierSupport().getMaxIdentifierLength(), adjustedName.length() ) ),
				tableNameIdentifier.isQuoted()
		);
		this.qualifiedTableName = creationContext.getSqlStringGenerationContext().format(
				new QualifiedTableName( catalogIdentifier, schemaIdentifier, temporaryTableNameIdentifier )
		);
		this.temporaryTableKind = temporaryTableKind;
		this.dialect = dialect;
		if ( hasSessionUidColumn ) {
			final var typeConfiguration = creationContext.getTypeConfiguration();
			final BasicType<UUID> uuidType = typeConfiguration.getBasicTypeRegistry().resolve(
					StandardBasicTypes.UUID_CHAR
			);
			final Size size = dialect.getSizeStrategy().resolveSize(
					uuidType.getJdbcType(),
					uuidType.getJavaTypeDescriptor(),
					null,
					null,
					null
			);
			this.sessionUidColumn = new TemporaryTableSessionUidColumn(
					this,
					uuidType,
					typeConfiguration.getDdlTypeRegistry().getTypeName(
							uuidType.getJdbcType().getDdlTypeCode(),
							size,
							uuidType
					),
					size
			);
		}
		else {
			this.sessionUidColumn = null;
		}
		final List<TemporaryTableColumn> columns = columnInitializer.apply( this );
		if ( sessionUidColumn != null ) {
			columns.add( sessionUidColumn );
		}
		this.columns = columns;
		this.primaryKeyColumns = columns.stream().allMatch( TemporaryTableColumn::isPrimaryKey )
				? columns
				: columns.stream().filter( TemporaryTableColumn::isPrimaryKey ).toList();

		if ( columns.size() > 1 ) {
			final ArrayList<TemporaryTableColumn> columnsForExport = new ArrayList<>( columns );
			creationContext.getBootModel().getMappingResolutionOptions().getColumnOrderingStrategy()
					.orderTemporaryTableColumns( columnsForExport, creationContext.getMetadata() );
			this.columnsForExport = columnsForExport;
		}
		else {
			this.columnsForExport = columns;
		}
	}

	public static TemporaryTable createIdTable(
			PersistentClass persistentClass,
			Function<String, String> temporaryTableNameAdjuster,
			TemporaryTableKind temporaryTableKind,
			Dialect dialect,
			RuntimeModelCreationContext runtimeModelCreationContext) {
		return createIdTable(
				persistentClass,
				temporaryTableNameAdjuster,
				temporaryTableKind,
				dialect,
				runtimeModelCreationContext,
				Map.of()
		);
	}

	public static TemporaryTable createIdTable(
			PersistentClass persistentClass,
			Function<String, String> temporaryTableNameAdjuster,
			TemporaryTableKind temporaryTableKind,
			Dialect dialect,
			RuntimeModelCreationContext runtimeModelCreationContext,
			Map<String, Column> updateColumns) {
		return new TemporaryTable(
				persistentClass,
				temporaryTableNameAdjuster,
				temporaryTableKind,
				dialect,
				runtimeModelCreationContext,
				temporaryTable -> {
					final MetadataImplementor metadata = runtimeModelCreationContext.getMetadata();
					final List<TemporaryTableColumn> columns = new ArrayList<>();

					for ( Column column : persistentClass.getKey().getColumns() ) {
							columns.add(
									new TemporaryTableColumn(
											temporaryTable,
											column.getText( dialect ),
											column.getType( metadata ),
											column.getSqlType( metadata ),
											column.getColumnSize( dialect, metadata ),
											column.isNullable(),
											true
									)
							);
					}
					updateColumns.forEach( (name, column) -> columns.add( temporaryTable.stagingColumn(
							name,
							column,
							metadata,
							column.getSqlTypeCode( metadata ),
							null
					) ) );
					temporaryTable.addOptionalTableKeys( persistentClass, runtimeModelCreationContext, columns );
					return columns;
				}
		);
	}

	/**
	 * Creates the log of the identifiers of the entities of a hierarchy which
	 * mutation queries, and then the session, modified during the current
	 * transaction. Each row holds an identifier, the kind of change, and
	 * the uid of the statement or session batch which logged it. A shared
	 * persistent log also identifies the transaction owning the row.
	 */
	public static TemporaryTable createChangeLog(
			PersistentClass persistentClass,
			Function<String, String> temporaryTableNameAdjuster,
			TemporaryTableKind temporaryTableKind,
			Dialect dialect,
			RuntimeModelCreationContext runtimeModelCreationContext) {
		return new TemporaryTable(
				persistentClass,
				temporaryTableNameAdjuster,
				temporaryTableKind,
				true,
				dialect,
				runtimeModelCreationContext,
				temporaryTable -> {
					final var metadata = runtimeModelCreationContext.getMetadata();
					final List<TemporaryTableColumn> columns = new ArrayList<>();
					for ( var column : persistentClass.getKey().getColumns() ) {
						columns.add( new TemporaryTableColumn(
								temporaryTable,
								column.getText( dialect ),
								column.getType( metadata ),
								column.getSqlType( metadata ),
								column.getColumnSize( dialect, metadata ),
								column.isNullable(),
								true
						) );
					}
					temporaryTable.addOptionalTableKeys( persistentClass, runtimeModelCreationContext, columns );
					temporaryTable.addChangeLogColumns( columns, runtimeModelCreationContext );
					return columns;
				}
		);
	}

	private void addChangeLogColumns(
			List<TemporaryTableColumn> columns,
			RuntimeModelCreationContext context
	) {
		final var types = context.getTypeConfiguration();
		final var integer = types.getBasicTypeForJavaType( Integer.class );
		final var size = dialect.getSizeStrategy().resolveSize(
				integer.getJdbcType(),
				integer.getJavaTypeDescriptor(),
				null,
				null,
				null
		);
		changeColumn = new TemporaryTableColumn(
				this,
				availableName( columns, "hib_change" ),
				integer,
				types.getDdlTypeRegistry().getTypeName( integer.getJdbcType().getDdlTypeCode(), size, integer ),
				size,
				false
		);
		columns.add( changeColumn );
		if ( temporaryTableKind == TemporaryTableKind.PERSISTENT ) {
			transactionUidColumn = new TemporaryTableColumn(
					this,
					availableName( columns, "hib_tx" ),
					sessionUidColumn.getJdbcMapping(),
					sessionUidColumn.getSqlTypeDefinition(),
					sessionUidColumn.getSize(),
					false
			);
			columns.add( transactionUidColumn );
		}
	}

	private static String availableName(List<TemporaryTableColumn> columns, String base) {
		var name = base;
		int index = 0;
		while ( containsColumn( columns, name ) ) {
			name = base + "_" + index++;
		}
		return name;
	}

	public @Nullable TemporaryTableColumn getChangeColumn() {
		return changeColumn;
	}

	public @Nullable TemporaryTableColumn getTransactionUidColumn() {
		return transactionUidColumn;
	}

	public static TemporaryTable createEntityTable(
			PersistentClass persistentClass,
			Function<String, String> temporaryTableNameAdjuster,
			TemporaryTableKind temporaryTableKind,
			Dialect dialect,
			RuntimeModelCreationContext runtimeModelCreationContext) {
		return createEntityTable(
				persistentClass,
				temporaryTableNameAdjuster,
				temporaryTableKind,
				dialect,
				runtimeModelCreationContext,
				false
		);
	}

	public static TemporaryTable createEntityTable(
			PersistentClass persistentClass,
			Function<String, String> temporaryTableNameAdjuster,
			TemporaryTableKind temporaryTableKind,
			Dialect dialect,
			RuntimeModelCreationContext runtimeModelCreationContext,
			boolean useEntityIdentifier
	) {
		return new TemporaryTable(
				persistentClass,
				temporaryTableNameAdjuster,
				temporaryTableKind,
				dialect,
				runtimeModelCreationContext,
				temporaryTable -> {
					final MetadataImplementor metadata = runtimeModelCreationContext.getMetadata();
					final List<TemporaryTableColumn> columns = new ArrayList<>();
					final Set<Identifier> columnNames = new TreeSet<>();
					final List<Column> rootKeyColumns = persistentClass.getRootClass().getKey().getColumns();
					final boolean identityColumn = rootKeyColumns.size() == 1 && rootKeyColumns.get( 0 ).isIdentity();
					final boolean isExternallyGenerated;
					if ( identityColumn ) {
						isExternallyGenerated = false;
						final List<Column> keyColumns = persistentClass.getKey().getColumns();
						assert keyColumns.size() == 1;
						final Column column = keyColumns.get( 0 );
						final String columnName = ENTITY_TABLE_IDENTITY_COLUMN;
						String sqlTypeName = "";
						if ( dialect.getIdentityColumnSupport().hasDataTypeInIdentityColumn() ) {
							sqlTypeName = column.getSqlType( metadata ) + " ";
						}
						sqlTypeName = sqlTypeName + dialect.getIdentityColumnSupport()
								.getIdentityColumnString( column.getSqlTypeCode( metadata ) );
						columnNames.add( Identifier.toIdentifier( columnName ) );
						columns.add(
								new TemporaryTableColumn(
										temporaryTable,
										columnName,
										column.getType( metadata ),
										sqlTypeName,
										column.getColumnSize( dialect, metadata ),
										// Always report as nullable as the identity column string usually includes the not null constraint
										true,//column.isNullable()
										true
								)
						);
					}
					else if ( useEntityIdentifier ) {
						// The identifier is already available in the staging insert.
						// There is no need for a synthetic row number.
						isExternallyGenerated = false;
					}
					else {
						// This is a bit fishy, because for the generator to exist in this map,
						// the EntityPersister already has to be built. Currently, we have
						// no other way to understand what generators do until we have a boot
						// model representation of the generator information, so this will have
						// to do
						final Generator identifierGenerator = runtimeModelCreationContext.getGenerators()
								.get( persistentClass.getRootClass().getEntityName() );
						assert identifierGenerator != null;

						isExternallyGenerated = !(identifierGenerator instanceof OnExecutionGenerator generator
							&& generator.generatedOnExecution());
					}
					forEachTemporaryTableColumn(
							runtimeModelCreationContext,
							temporaryTable,
							persistentClass.getIdentifier(),
							(table, temporaryTableColumn) -> {
								columnNames.add( Identifier.toIdentifier( temporaryTableColumn.getColumnName() ) );
								columns.add( new TemporaryTableColumn(
										temporaryTableColumn.getContainingTable(),
										temporaryTableColumn.getColumnName(),
										temporaryTableColumn.getJdbcMapping(),
										temporaryTableColumn.getSqlTypeDefinition(),
										temporaryTableColumn.getSize(),
										// We have to set the identity column after the root table insert
										identityColumn || isExternallyGenerated,
										!identityColumn && !isExternallyGenerated,
										temporaryTableColumn.getSqlTypeCode(),
										temporaryTableColumn.getValueTransformer()
								) );
							}
					);

					final Value discriminator = persistentClass.getDiscriminator();
					if ( discriminator != null && !discriminator.getSelectables().get( 0 ).isFormula() ) {
						forEachTemporaryTableColumn(
								runtimeModelCreationContext,
								temporaryTable,
								discriminator,
								(table, temporaryTableColumn) -> {
									columnNames.add( Identifier.toIdentifier( temporaryTableColumn.getColumnName() ) );
									columns.add( new TemporaryTableColumn(
													temporaryTableColumn.getContainingTable(),
													temporaryTableColumn.getColumnName(),
													temporaryTableColumn.getJdbcMapping(),
													temporaryTableColumn.getSqlTypeDefinition(),
													temporaryTableColumn.getSize(),
													// We have to set the identity column after the root table insert
													discriminator.isNullable(),
													false,
													temporaryTableColumn.getSqlTypeCode(),
													temporaryTableColumn.getValueTransformer()
											)
									);
								}
						);
					}

					// Collect all columns for all entity subtype attributes
					final var temporaryTableColumns = new LinkedHashMap<String, Map<Table, TemporaryTableColumn>>();
					for ( Property property : persistentClass.getPropertyClosure() ) {
						if ( !property.isSynthetic() ) {
							forEachTemporaryTableColumn(
									runtimeModelCreationContext,
									temporaryTable,
									property.getValue(),
									(table, temporaryTableColumn) ->
											temporaryTableColumns.computeIfAbsent( temporaryTableColumn.getColumnName(), k -> new LinkedHashMap<>() )
													.put( table, temporaryTableColumn )
							);
						}
					}
					for ( Map.Entry<String, Map<Table, TemporaryTableColumn>> entry : temporaryTableColumns.entrySet() ) {
						final Map<Table, TemporaryTableColumn> columnsPerTable = entry.getValue();
						if ( columnsPerTable.size() == 1 && !columnNames.contains( Identifier.toIdentifier( entry.getKey() ) ) ) {
							columns.add( columnsPerTable.values().iterator().next() );
						}
						else {
							for ( Map.Entry<Table, TemporaryTableColumn> columnsEntry : columnsPerTable.entrySet() ) {
								final var temporaryTableColumn = columnsEntry.getValue();
								final var tableNameIdentifier = new Identifier( columnsEntry.getKey().getName(), columnsEntry.getKey().isQuoted() );
								final var tableName = tableNameIdentifier.render( dialect );
								int counter = 0;
								Identifier columnName;
								do {
									columnName = Identifier.toIdentifier(
											tableName.replace(
													tableNameIdentifier.getText(),
													tableNameIdentifier.getText()
												+ counter + "_" + temporaryTableColumn.getColumnName()
											),
											tableNameIdentifier.isQuoted()
									);
									counter++;
								}
								while ( !columnNames.add( columnName ) );

								columns.add( new TemporaryTableColumn(
										temporaryTableColumn.getContainingTable(),
										columnName.render( dialect ),
										temporaryTableColumn.getJdbcMapping(),
										temporaryTableColumn.getSqlTypeDefinition(),
										temporaryTableColumn.getSize(),
										temporaryTableColumn.isNullable(),
										false,
										temporaryTableColumn.getSqlTypeCode(),
										temporaryTableColumn.getValueTransformer()
								) );
							}
						}
					}

					if ( isExternallyGenerated ) {
						final var typeConfiguration = metadata.getTypeConfiguration();
						// We add a special row number column that we can use to identify and join rows
						final BasicType<Integer> integerBasicType = typeConfiguration.getBasicTypeForJavaType( Integer.class );
						final String rowNumberType;
						if ( dialect.getWindowFunctionSupport()
								.supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS ) ) {
							rowNumberType = typeConfiguration.getDdlTypeRegistry().getTypeName(
									integerBasicType.getJdbcType().getDdlTypeCode(),
									dialect.getSizeStrategy().resolveSize(
											integerBasicType.getJdbcType(),
											integerBasicType.getJavaTypeDescriptor(),
											null,
											null,
											null
									),
									integerBasicType
							);
						}
						else if ( dialect.getIdentityColumnSupport().supportsIdentityColumns() ) {
							rowNumberType = typeConfiguration.getDdlTypeRegistry().getTypeName(
									integerBasicType.getJdbcType().getDdlTypeCode(),
									dialect.getSizeStrategy().resolveSize(
											integerBasicType.getJdbcType(),
											integerBasicType.getJavaTypeDescriptor(),
											null,
											null,
											null
									),
									integerBasicType
							) + " " + dialect.getIdentityColumnSupport()
													.getIdentityColumnString( integerBasicType.getJdbcType().getDdlTypeCode() );
						}
						else {
							CORE_LOGGER.multiTableInsertNotAvailable( persistentClass.getEntityName() );
							rowNumberType = typeConfiguration.getDdlTypeRegistry().getTypeName(
									integerBasicType.getJdbcType().getDdlTypeCode(),
									dialect.getSizeStrategy().resolveSize(
											integerBasicType.getJdbcType(),
											integerBasicType.getJavaTypeDescriptor(),
											null,
											null,
											null
									),
									integerBasicType
							);
						}
						columns.add(
								new TemporaryTableColumn(
										temporaryTable,
										ENTITY_ROW_NUMBER_COLUMN,
										integerBasicType,
										rowNumberType,
										Size.nil(),
										false,
										true
								)
						);
					}
					return columns;
				}
		);
	}

	private static void forEachTemporaryTableColumn(
			RuntimeModelCreationContext creationContext,
			TemporaryTable temporaryTable,
			Value value,
			BiConsumer<Table, TemporaryTableColumn> consumer
	) {
		final var metadata = creationContext.getMetadata();
		final var dialect = metadata.getDatabase().getDialect();
		SqmMutationStrategyHelper.forEachSelectableMapping( "", value, metadata, (attributePath, selectable) -> {
			final var transformer = selectable.getValueTransformer( creationContext.getSessionFactoryAccess().getSessionFactory() );
			// A transformed column stores values of its own SQL type.
			final int sqlTypeCode = transformer == null
					? selectable.getType( metadata ).getJdbcType().getDdlTypeCode()
					: selectable.getSqlTypeCode( metadata );
			consumer.accept(
					selectable.getValue().getColumnContainer().requireTable(),
					temporaryTable.stagingColumn(
							selectable.getQuotedName( dialect ),
							selectable,
							metadata,
							sqlTypeCode,
							transformer
					)
			);
		} );
	}

	// A row that did not exist at selection time cannot be locked. Remember
	// its absence so a later UPDATE never overwrites a concurrent INSERT.
	private void addOptionalTableKeys(
			PersistentClass entity,
			RuntimeModelCreationContext context,
			List<TemporaryTableColumn> columns
	) {
		final var metadata = context.getMetadata();
		int index = 0;
		for ( var join : entity.getSubclassJoinClosure() ) {
			if ( join.isOptional() && !join.isInverse() ) {
				final var name = join.getTable().getQualifiedName( context.getSqlStringGenerationContext() );
				if ( !optionalTableKeys.containsKey( name ) ) {
					// A single component suffices even for a composite key.
					final var key = join.getKey().getColumns().get( 0 );
					while ( containsColumn( columns, "hib_present_" + index ) ) {
						index++;
					}
					final var column = stagingColumn(
							"hib_present_" + index++,
							key,
							metadata,
							key.getSqlTypeCode( metadata ),
							null
					);
					optionalTableKeys.put( name, column );
					columns.add( column );
				}
			}
		}
	}

	private static boolean containsColumn(List<TemporaryTableColumn> columns, String name) {
		for ( var column : columns ) {
			if ( name.equalsIgnoreCase( column.getColumnName() ) ) {
				return true;
			}
		}
		return false;
	}

	public @Nullable TemporaryTableColumn getOptionalTableKey(String tableExpression) {
		return optionalTableKeys.get( tableExpression );
	}

	/// Both entity tables and id tables store the physical values of mapped
	/// columns. A statement can omit any column it does not assign.
	private TemporaryTableColumn stagingColumn(
			String name,
			Column column,
			MetadataImplementor metadata,
			int sqlTypeCode,
			@Nullable ColumnValueTransformer transformer
	) {
		return new TemporaryTableColumn(
				this,
				name,
				column.getType( metadata ),
				column.getSqlType( metadata ),
				column.getColumnSize( dialect, metadata ),
				true,
				false,
				sqlTypeCode,
				transformer
		);
	}

	public List<TemporaryTableColumn> findTemporaryTableColumns(EntityPersister entityDescriptor, ModelPart modelPart) {
		final int offset = determineModelPartStartIndex( entityDescriptor, modelPart );
		if ( offset == -1 ) {
			throw new IllegalStateException( "Couldn't find matching temporary table columns for: " + modelPart );
		}
		final int end = offset + modelPart.getJdbcTypeCount();
		// Find a matching cte table column and set that at the current index
		return getColumns().subList( offset, end );
	}

	private static int determineModelPartStartIndex(EntityPersister entityDescriptor, ModelPart modelPart) {
		boolean hasIdentity = entityDescriptor.getGenerator().generatedOnExecution();
		// Entity with an identity column get HTE_IDENTITY as first column in the temporary table that we skip
		int offset = hasIdentity ? 1 : 0;
		final int idResult = determineIdStartIndex( offset, entityDescriptor, modelPart );
		if ( idResult <= 0 ) {
			return -idResult;
		}
		offset = idResult;
		final EntityDiscriminatorMapping discriminatorMapping = entityDescriptor.getDiscriminatorMapping();
		if ( discriminatorMapping != null && discriminatorMapping.hasPhysicalColumn() && !discriminatorMapping.isFormula() ) {
			if ( modelPart == discriminatorMapping ) {
				return offset;
			}
			offset += discriminatorMapping.getJdbcTypeCount();
		}
		final AttributeMappingsList attributeMappings = entityDescriptor.getAttributeMappings();
		for ( int i = 0; i < attributeMappings.size(); i++ ) {
			AttributeMapping attribute = attributeMappings.get( i );
			if ( !( attribute instanceof PluralAttributeMapping ) ) {
				final int result = determineModelPartStartIndex( offset, attribute, modelPart );
				if ( result <= 0 ) {
					return -result;
				}
				offset = result;
			}
		}
		return -1;
	}

	private static int determineIdStartIndex(int offset, EntityPersister entityDescriptor, ModelPart modelPart) {
		final int originalOffset = offset;
		do {
			final EntityIdentifierMapping identifierMapping = entityDescriptor.getIdentifierMapping();
			final int result = determineModelPartStartIndex( originalOffset, identifierMapping, modelPart );
			offset = result;
			if ( result <= 0 ) {
				break;
			}
			entityDescriptor = (EntityPersister) entityDescriptor.getSuperMappingType();
		} while ( entityDescriptor != null );

		return offset;
	}

	private static int determineModelPartStartIndex(int offset, ModelPart modelPart, ModelPart modelPartToFind) {
		if ( modelPart == modelPartToFind ) {
			return -offset;
		}
		if ( modelPart instanceof EntityValuedModelPart entityValuedModelPart ) {
			final ModelPart keyPart =
					modelPart instanceof Association association
							? association.getForeignKeyDescriptor()
							: entityValuedModelPart.getEntityMappingType().getIdentifierMapping();
			return determineModelPartStartIndex( offset, keyPart, modelPartToFind );
		}
		else if ( modelPart instanceof EmbeddableValuedModelPart embeddablePart ) {
			final AttributeMappingsList attributeMappings =
					embeddablePart.getEmbeddableTypeDescriptor().getAttributeMappings();
			for ( int i = 0; i < attributeMappings.size(); i++ ) {
				final AttributeMapping mapping = attributeMappings.get( i );
				final int result = determineModelPartStartIndex( offset, mapping, modelPartToFind );
				if ( result <= 0 ) {
					return result;
				}
				offset = result;
			}
			return offset;
		}
		else if ( modelPart instanceof BasicValuedModelPart basicModelPart
				&& !basicModelPart.isInsertable()
				&& !(modelPart instanceof AttributeMapping attributeMapping && isPartOfId( attributeMapping )) ) {
			return offset;
		}
		else {
			return offset + modelPart.getJdbcTypeCount();
		}
	}

	public boolean isRowNumberGenerated() {
		// Only assign a value for the rowNumber column if it isn't using an identity insert
		return !dialect.getWindowFunctionSupport().supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS )
			&& dialect.getIdentityColumnSupport().supportsIdentityColumns();
	}

	@Override
	public String getQualifiedTableName() {
		return qualifiedTableName;
	}

	@Override
	public TemporaryTableKind getTemporaryTableKind() {
		return temporaryTableKind;
	}

	/// The key of an id table, including its session uid but excluding any
	/// values saved only by update statements.
	public List<TemporaryTableColumn> getPrimaryKeyColumns() {
		return primaryKeyColumns;
	}

	public List<TemporaryTableColumn> getColumns() {
		return columns;
	}

	@Override
	public List<TemporaryTableColumn> getColumnsForExport() {
		return columnsForExport;
	}

	@Override
	public TemporaryTableSessionUidColumn getSessionUidColumn() {
		return sessionUidColumn;
	}

	public String getTableExpression() {
		return qualifiedTableName;
	}

	@Override
	public String getContributor() {
		return contributor;
	}

	@Override
	public String getExportIdentifier() {
		return getQualifiedTableName();
	}

	public Dialect getDialect() {
		return this.dialect;
	}
}
