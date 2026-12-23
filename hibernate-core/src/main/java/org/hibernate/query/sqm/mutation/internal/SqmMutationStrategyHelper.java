package org.hibernate.query.sqm.mutation.internal;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableBoolean;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.mapping.Any;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DependantValue;
import org.hibernate.mapping.OneToMany;
import org.hibernate.mapping.OneToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.mapping.Association;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.AttributeMappingsList;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.DiscriminatedAssociationModelPart;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.metamodel.mapping.internal.EmbeddedAttributeMapping;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.AbstractUpdateOrDeleteStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.cte.CteTableGroup;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import jakarta.annotation.Nullable;

import static java.util.Collections.singletonList;
import static org.hibernate.internal.util.collections.ArrayHelper.toStringArray;
import static org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper.matchingIdColumn;
import static org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper.storedIdEquality;

/**
 * @author Steve Ebersole
 */
public class SqmMutationStrategyHelper {
	private static final String KEY_TARGET_ALIAS = "key_target_";

	private SqmMutationStrategyHelper() {
	}

	private static boolean hasCollections(EntityMappingType entityDescriptor) {
		if ( entityDescriptor.getEntityPersister().hasCollections() ) {
			return true;
		}
		for ( var subMappingType : entityDescriptor.getSubMappingTypes() ) {
			if ( subMappingType.getEntityPersister().hasCollections() ) {
				return true;
			}
		}
		return false;
	}

	public static boolean hasCollectionTableDeletes(EntityMappingType entityDescriptor) {
		return hasCollectionTableDeletes( entityDescriptor, null );
	}

	public static boolean hasCollectionTableDeletes(
			EntityMappingType entityDescriptor,
			@Nullable Set<String> affectedTables) {
		final var found = new MutableBoolean();
		visitCollectionTables( entityDescriptor, attribute -> {
			final var table = attribute.getSeparateCollectionTable();
			if ( table != null
					&& ( affectedTables == null || affectedTables.contains( table ) )
					&& !attribute.getCollectionDescriptor().isCascadeDeleteEnabled() ) {
				found.setValue( true );
			}
		} );
		return found.getValue();
	}

	public static void visitCollectionTables(
			EntityMappingType entityDescriptor,
			Consumer<PluralAttributeMapping> consumer) {
		if ( !hasCollections( entityDescriptor ) ) {
			// none to clean-up
			return;
		}

		entityDescriptor.visitSubTypeAttributeMappings(
				attributeMapping -> {
					if ( attributeMapping instanceof PluralAttributeMapping ) {
						consumer.accept( (PluralAttributeMapping) attributeMapping );
					}
					else if ( attributeMapping instanceof EmbeddedAttributeMapping ) {
						visitCollectionTables(
								(EmbeddedAttributeMapping) attributeMapping,
								consumer
						);
					}
				}
		);
	}

	private static void visitCollectionTables(
			EmbeddedAttributeMapping attributeMapping,
			Consumer<PluralAttributeMapping> consumer) {
		attributeMapping.visitSubParts(
				modelPart -> {
					if ( modelPart instanceof PluralAttributeMapping ) {
						consumer.accept( (PluralAttributeMapping) modelPart );
					}
					else if ( modelPart instanceof EmbeddedAttributeMapping ) {
						visitCollectionTables(
								(EmbeddedAttributeMapping) modelPart,
								consumer
						);
					}
				},
				null
		);
	}

	public static void visitCollectionTableDeletes(
			EntityMappingType entityDescriptor,
			BiFunction<TableReference, PluralAttributeMapping, Predicate> restrictionProducer,
			JdbcParameterBindings jdbcParameterBindings,
			QueryOptions queryOptions,
			Consumer<JdbcOperationQueryMutation> jdbcMutationConsumer) {
		if ( !hasCollections( entityDescriptor ) ) {
			// none to clean-up
			return;
		}
		entityDescriptor.visitSubTypeAttributeMappings(
				attributeMapping -> {
					if ( attributeMapping instanceof PluralAttributeMapping ) {
						visitCollectionTableDeletes(
								(PluralAttributeMapping) attributeMapping,
								restrictionProducer,
								jdbcParameterBindings,
								queryOptions,
								jdbcMutationConsumer
						);
					}
					else if ( attributeMapping instanceof EmbeddedAttributeMapping ) {
						visitCollectionTableDeletes(
								(EmbeddedAttributeMapping) attributeMapping,
								restrictionProducer,
								jdbcParameterBindings,
								queryOptions,
								jdbcMutationConsumer
						);
					}
				}
		);
	}

	private static void visitCollectionTableDeletes(
			EmbeddedAttributeMapping attributeMapping,
			BiFunction<TableReference, PluralAttributeMapping, Predicate> restrictionProducer,
			JdbcParameterBindings jdbcParameterBindings,
			QueryOptions queryOptions,
			Consumer<JdbcOperationQueryMutation> jdbcMutationConsumer) {
		attributeMapping.visitSubParts(
				modelPart -> {
					if ( modelPart instanceof PluralAttributeMapping ) {
						visitCollectionTableDeletes(
								(PluralAttributeMapping) modelPart,
								restrictionProducer,
								jdbcParameterBindings,
								queryOptions,
								jdbcMutationConsumer
						);
					}
					else if ( modelPart instanceof EmbeddedAttributeMapping ) {
						visitCollectionTableDeletes(
								(EmbeddedAttributeMapping) modelPart,
								restrictionProducer,
								jdbcParameterBindings,
								queryOptions,
								jdbcMutationConsumer
						);
					}
				},
				null
		);
	}

	private static void visitCollectionTableDeletes(
			PluralAttributeMapping attributeMapping,
			BiFunction<TableReference, PluralAttributeMapping, Predicate> restrictionProducer,
			JdbcParameterBindings jdbcParameterBindings,
			QueryOptions queryOptions,
			Consumer<JdbcOperationQueryMutation> jdbcOperationConsumer) {
		final String separateCollectionTable = attributeMapping.getSeparateCollectionTable();
		// Skip deleting rows in collection tables if cascade delete is enabled
		if ( separateCollectionTable == null || attributeMapping.getCollectionDescriptor().isCascadeDeleteEnabled() ) {
			return;
		}
		final SessionFactoryImplementor sessionFactory = attributeMapping.getCollectionDescriptor().getFactory();
		// element-collection or many-to-many - delete the collection-table row
		final NamedTableReference tableReference = new NamedTableReference(
			separateCollectionTable,
			DeleteStatement.DEFAULT_ALIAS,
			true
		);

		final AbstractUpdateOrDeleteStatement sqlAst;
		if ( attributeMapping.getSoftDeleteMapping() != null ) {
			final Assignment softDeleteAssignment = attributeMapping
				.getSoftDeleteMapping()
				.createSoftDeleteAssignment( tableReference );
			sqlAst = new UpdateStatement(
				tableReference,
				singletonList( softDeleteAssignment ),
				restrictionProducer.apply( tableReference, attributeMapping )
			);
		}
		else {
			final var deleteStatement = new DeleteStatement(
				tableReference,
				restrictionProducer.apply( tableReference, attributeMapping )
			);
			attributeMapping.getCollectionDescriptor().getStateManagement().getMutationQueryIntegration()
					.interpretCollectionTableDelete( attributeMapping, deleteStatement,
							statement -> jdbcOperationConsumer.accept( translate( statement, sessionFactory,
									jdbcParameterBindings, queryOptions ) ) );
			return;
		}
		jdbcOperationConsumer.accept( translate( sqlAst, sessionFactory, jdbcParameterBindings, queryOptions ) );
	}

	/// A left join to an unused subclass or secondary table cannot restrict the
	/// rows of the root table. In that case the UPDATE itself can match and count them.
	public static @Nullable UpdateStatement directUpdate(
			EntityPersister entity,
			TableGroup group,
			List<Assignment> assignments,
			@Nullable Predicate restriction
	) {
		if ( entity.getMutationQuerySupport() == null
				&& !entity.isInherited()
				&& group.getPrimaryTableReference() instanceof NamedTableReference root
				&& !( root instanceof UnionTableReference )
				&& root.getTableExpression().equals( entity.getTableName() )
				&& !group.hasRealJoins()
				&& group.getTableReferenceJoins().stream().allMatch( join -> join.getJoinType() == SqlAstJoinType.LEFT )
				&& ColumnReferenceCheckingSqlAstWalker.canUseDirectRestriction( root, restriction, assignments ) ) {
			return new UpdateStatement( root, assignments, restriction );
		}
		return null;
	}

	public static int executeMutation(
			JdbcOperationQueryMutation mutation,
			JdbcParameterBindings bindings,
			ExecutionContext context
	) {
		final var session = context.getSession();
		return session.getJdbcServices().getJdbcMutationExecutor().execute(
				mutation,
				bindings,
				session.getJdbcCoordinator().getStatementPreparer()::prepareStatement,
				(count, statement) -> {},
				context
		);
	}

	public static JdbcOperationQueryMutation translate(
			MutationStatement statement,
			SessionFactoryImplementor sessionFactory,
			JdbcParameterBindings jdbcParameterBindings,
			QueryOptions queryOptions
	) {
		return sessionFactory.getJdbcServices().getJdbcEnvironment()
				.getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.QueryMutation( sessionFactory, statement ) )
				.translate( jdbcParameterBindings, queryOptions );
	}

	public static Expression collectionKeyExpression(TableReference table, PluralAttributeMapping attribute) {
		final var key = attribute.getKeyDescriptor();
		final var columns = new ArrayList<ColumnReference>( key.getJdbcTypeCount() );
		key.visitKeySelectables( (i, selectable) -> columns.add( new ColumnReference( table, selectable ) ) );
		return columns.size() == 1 ? columns.get( 0 ) : new SqlTuple( columns, key.getKeyPart() );
	}

	/// Compare a collection's foreign key directly with the matching IDs when
	/// they share a representation. Otherwise select the referenced owner values.
	public static Predicate collectionKeyRestriction(
			Expression key,
			PluralAttributeMapping attributeMapping,
			EntityMappingType entityDescriptor,
			QuerySpec idSubQuery
	) {
		final var target = attributeMapping.getKeyDescriptor().getTargetPart();
		if ( target.isEntityIdentifierMapping() ) {
			final var column = key.getColumnReference();
			final var equality = column == null
					? null
					: storedIdEquality( target.getSelectable( 0 ).getValueTransformer() );
			if ( equality == null ) {
				return new InSubQueryPredicate( key, idSubQuery, false );
			}
			final var other = storedIdEquality( column.getValueTransformer() );
			if ( other != null && equality.canCompareDirectlyWith( other ) ) {
				return new InSubQueryPredicate( column.withoutValueTransformer(), idSubQuery, false );
			}
		}
		final var keySubQuery = createCollectionKeySubQuery(
				attributeMapping,
				entityDescriptor,
				id -> {
					final var column = id.getColumnReference();
					return new InSubQueryPredicate( column == null ? id : matchingIdColumn( column ), idSubQuery, false );
				}
		);
		return new InSubQueryPredicate( key, keySubQuery, false );
	}

	/**
	 * Select the referenced columns of the collection owner for the matching identifiers.
	 */
	public static QuerySpec createCollectionKeySubQuery(
			PluralAttributeMapping attributeMapping,
			EntityMappingType entityDescriptor,
			Function<Expression, Predicate> idRestriction) {
		final var targetPart = attributeMapping.getKeyDescriptor().getTargetPart();
		// In a table-per-class hierarchy a sibling may have an unrelated column
		// of the same name. Only query the types which own this collection.
		final var owner = attributeMapping.getCollectionDescriptor().getOwnerEntityPersister();
		final var source = entityDescriptor.isTypeOrSuperType( owner ) ? entityDescriptor : owner;
		final var targetTable = keyTargetTable( source, targetPart );
		final var keySubQuery = new QuerySpec( false, 1 );
		keySubQuery.getFromClause().addRoot(
				new StandardTableGroup(
						true,
						new NavigablePath( targetTable.getTableExpression() ),
						source,
						null,
						targetTable,
						null,
						source.getEntityPersister().getFactory()
				)
		);
		targetPart.forEachSelectable(
				(index, selectable) -> keySubQuery.getSelectClause().addSqlSelection(
						new SqlSelectionImpl( index, new ColumnReference( targetTable, selectable ) )
				)
		);
		final var tableKey = new TableKeyExpressionCollector( source );
		visitTableKeyColumns(
				source,
				targetTable.getTableExpression(),
				(index, selectable) -> tableKey.apply( new ColumnReference( targetTable, selectable ) )
		);
		keySubQuery.applyPredicate( idRestriction.apply( tableKey.buildKeyExpression() ) );
		return keySubQuery;
	}

	private static NamedTableReference keyTargetTable(EntityMappingType entityDescriptor, ValuedModelPart targetPart) {
		if ( entityDescriptor.getEntityPersister() instanceof UnionSubclassEntityPersister persister ) {
			// every table of the union has the target columns
			return new UnionTableReference(
					persister.getTableName(),
					toStringArray( persister.getQuerySpaces() ),
					KEY_TARGET_ALIAS
			);
		}
		else {
			return new NamedTableReference( targetPart.getContainingTableExpression(), KEY_TARGET_ALIAS );
		}
	}

	private static void visitTableKeyColumns(
			EntityMappingType entityDescriptor,
			String tableExpression,
			SelectableConsumer consumer) {
		final var tableKeyColumns = new MutableObject<Consumer<SelectableConsumer>>();
		entityDescriptor.visitConstraintOrderedTables(
				(table, tableKeyColumnVisitationSupplier) -> {
					if ( !tableKeyColumns.isSet() && table.equals( tableExpression ) ) {
						tableKeyColumns.set( tableKeyColumnVisitationSupplier.get() );
					}
				}
		);
		if ( tableKeyColumns.isSet() ) {
			tableKeyColumns.get().accept( consumer );
		}
		else {
			// a union of the tables of subclasses
			entityDescriptor.getIdentifierMapping().forEachSelectable( consumer );
		}
	}

	/**
	 * Returns the entity descriptors whose soft-delete tables need to be updated.
	 * Only {@code TABLE_PER_CLASS} requires multiple targets (one per concrete
	 * subtype table); other inheritance strategies share a single soft-delete table.
	 */
	public static List<EntityMappingType> softDeleteTargets(EntityMappingType entityDescriptor) {
		if ( entityDescriptor.getEntityPersister() instanceof UnionSubclassEntityPersister ) {
			// TABLE_PER_CLASS: each concrete subtype has its own table with the soft-delete column
			final var targets = new ArrayList<EntityMappingType>();
			targets.add( entityDescriptor );
			targets.addAll( entityDescriptor.getSubMappingTypes() );
			return targets;
		}
		else {
			return singletonList( entityDescriptor );
		}
	}

	public static boolean isId(JdbcMappingContainer type) {
		return type instanceof EntityIdentifierMapping
			|| type instanceof AttributeMapping attributeMapping && isPartOfId( attributeMapping );
	}

	public static boolean isPartOfId(AttributeMapping attributeMapping) {
		return attributeMapping.getDeclaringType() instanceof EmbeddableMappingType embeddableMappingType
			&& (embeddableMappingType.getEmbeddedValueMapping().isEntityIdentifierMapping()
				|| isId( embeddableMappingType.getEmbeddedValueMapping() ));
	}

	public static void forEachSelectableMapping(String prefix, ModelPart modelPart, BiConsumer<String, SelectableMapping> consumer) {
		if ( modelPart instanceof BasicValuedModelPart basicModelPart ) {
			if ( basicModelPart.isInsertable()
					|| modelPart instanceof AttributeMapping attributeMapping
							&& isPartOfId( attributeMapping ) ) {
				consumer.accept( prefix, basicModelPart );
			}
		}
		else if ( modelPart instanceof EntityValuedModelPart entityPart ) {
			final Association association = (Association) modelPart;
			if ( association.getForeignKeyDescriptor() == null ) {
				// This is expected to happen when processing a
				// PostInitCallbackEntry because the callbacks
				// are not ordered. The exception is caught in
				// MappingModelCreationProcess.executePostInitCallbacks()
				// and the callback is re-queued.
				throw new IllegalStateException( "ForeignKeyDescriptor not ready for [" + association.getPartName() + "] on entity: " + modelPart.findContainingEntityMapping().getEntityName() );
			}
			if ( association.getSideNature() != ForeignKeyDescriptor.Nature.KEY ) {
				// Inverse one-to-one receives no column
				return;
			}
			if ( association instanceof ToOneAttributeMapping toOneMapping ) {
				final EntityPersister declaringEntityPersister = toOneMapping.findContainingEntityMapping()
						.getEntityPersister();
				final int tableIndex = findTableIndex(
						declaringEntityPersister,
						toOneMapping.getIdentifyingColumnsTableExpression()
				);
				if ( declaringEntityPersister.isInverseTable( tableIndex ) ) {
					// Actually, this is like ForeignKeyDescriptor.Nature.TARGET,
					// but for some reason it isn't
					return;
				}
			}
			final ValuedModelPart targetPart = association.getForeignKeyDescriptor().getTargetPart();
			final String newPrefix = targetPart instanceof AttributeMapping attributeMapping
					? prefix + "_" + attributeMapping.getAttributeName()
					: prefix;
			forEachSelectableMapping(
					newPrefix,
					association.getForeignKeyDescriptor().getKeyPart(),
					consumer
			);
		}
		else if ( modelPart instanceof DiscriminatedAssociationModelPart discriminatedPart ) {
			final String newPrefix = prefix + "_" + discriminatedPart.getPartName() + "_";
			forEachSelectableMapping(
					newPrefix + "discriminator",
					discriminatedPart.getDiscriminatorMapping(),
					consumer
			);
			forEachSelectableMapping(
					newPrefix + "key",
					discriminatedPart.getKeyPart(),
					consumer
			);
		}
		else {
			final EmbeddableValuedModelPart embeddablePart = ( EmbeddableValuedModelPart ) modelPart;
			final AttributeMappingsList attributeMappings = embeddablePart.getEmbeddableTypeDescriptor().getAttributeMappings();
			if ( attributeMappings.size() == 0 ) {
				throw new IllegalStateException( "AttributeMappingsList not read yet on embeddable: " + embeddablePart );
			}
			for ( int i = 0; i < attributeMappings.size(); i++ ) {
				AttributeMapping mapping = attributeMappings.get( i );
				if ( !( mapping instanceof PluralAttributeMapping ) ) {
					final String newPrefix = modelPart.isVirtual() ? mapping.getAttributeName()
							: prefix + "_" + mapping.getAttributeName();
					forEachSelectableMapping( newPrefix, mapping, consumer );
				}
			}
		}
	}

	public static void forEachSelectableMapping(String prefix, Value value, BiConsumer<String, Column> consumer) {
		if ( value instanceof BasicValue || value instanceof Any.MetaValue || value instanceof Any.KeyValue ) {
			assert value.getSelectables().size() == 1;
			final Selectable selectable = value.getSelectables().get( 0 );
			if ( selectable instanceof Column column && value.isColumnInsertable( 0 ) ) {
				consumer.accept( prefix, column );
			}
		}
		else if ( value instanceof DependantValue dependantValue ) {
			forEachSelectableMapping( prefix, dependantValue.getWrappedValue(), consumer );
		}
		else if ( value instanceof ToOne toOne ) {
			if ( toOne instanceof OneToOne oneToOne && oneToOne.getMappedByProperty() != null ) {
				// Inverse to-one receives no column
				return;
			}
			final PersistentClass targetEntity = toOne.getBuildingContext().getMetadataCollector()
					.getEntityBinding( toOne.getReferencedEntityName() );
			final String targetAttributeName;
			final Value targetValue;
			if ( toOne.isReferenceToPrimaryKey() ) {
				targetValue = targetEntity.getIdentifier();
				targetAttributeName = targetEntity.getIdentifierProperty() != null
						? targetEntity.getIdentifierProperty().getName() : "id";
			}
			else {
				targetAttributeName = toOne.getReferencedPropertyName();
				targetValue = targetEntity.getReferencedProperty( toOne.getReferencedPropertyName() ).getValue();
			}
			// Attribute paths come from the target, but the columns must be this association's foreign key
			final Iterator<Selectable> keySelectables = toOne.getVirtualSelectables().iterator();
			forEachSelectableMapping(
					prefix + "_" + targetAttributeName,
					targetValue,
					(attributePath, targetColumn) -> {
						// Selectable could be either a Column or a Formula, but we only want to pass Columns to the consumer
						if ( keySelectables.next() instanceof Column keyColumn ) {
							consumer.accept( attributePath, keyColumn );
						}
					}
			);
		}
		else if ( value instanceof Any any ) {
			forEachSelectableMapping(
					prefix + "_discriminator",
					any.getDiscriminatorDescriptor() != null ? any.getDiscriminatorDescriptor() : any.getMetaMapping(),
					consumer
			);
			forEachSelectableMapping(
					prefix + "_key",
					any.getKeyDescriptor() != null ? any.getKeyDescriptor() : any.getKeyMapping(),
					consumer
			);
		}
		else if ( value instanceof Component component) {
			final int propertySpan = component.getPropertySpan();
			for ( int i = 0; i < propertySpan; i++ ) {
				final Property property = component.getProperty( i );
				final String newPrefix = component.isEmbedded() ? property.getName() : prefix + "_" + property.getName();
				forEachSelectableMapping( newPrefix, property.getValue(), consumer );
			}
		}
		else if ( value instanceof OneToMany || value instanceof Collection ) {
			// No-op
		}
		else {
			throw new UnsupportedOperationException( "Unsupported value type: " + value.getClass() );
		}
	}

	private static int findTableIndex(EntityPersister declaringEntityPersister, String tableExpression) {
		final String[] tableNames = declaringEntityPersister.getTableNames();
		for ( int i = 0; i < tableNames.length; i++ ) {
			if ( tableExpression.equals( tableNames[i] ) ) {
				return i;
			}
		}
		throw new IllegalStateException( "Couldn't find table index for [" + tableExpression + "] in: " + declaringEntityPersister.getEntityName() );
	}

	/// Project the key returned by a data-modifying CTE in identifier column order.
	public static QuerySpec selectReturnedKeys(CteTable table) {
		final var source = new NamedTableReference( table.getTableExpression(), "c" );
		final var keys = new QuerySpec( false );
		keys.getFromClause().addRoot( new CteTableGroup( source ) );
		for ( var column : table.getCteColumns() ) {
			final var key = new ColumnReference( source, column.getColumnExpression(), column.getJdbcMapping() );
			keys.getSelectClause().addSqlSelection( new SqlSelectionImpl( key ) );
		}
		return keys;
	}

	/// A temporal strategy may require an implicit version increment for a new
	/// revision. Do not add it if HQL already requested or assigned a version.
	public static boolean requiresVersionIncrement(
			SqmUpdateStatement<?> update,
			EntityPersister target,
			int[] assignedAttributes
	) {
		final var support = target.getMutationQuerySupport();
		return support != null && target.isVersioned() && !update.isVersioned()
				&& Arrays.binarySearch( assignedAttributes, target.getVersionPropertyIndex() ) < 0
				&& support.requiresVersionIncrement( target, assignedAttributes );
	}

	/// The positions of the attributes of the entity which the update assigns.
	public static int[] assignedAttributes(SqmUpdateStatement<?> sqmUpdate, EntityPersister entityDescriptor) {
		return assignedAttributes( sqmUpdate, entityDescriptor, false );
	}

	/// Assignments to excluded members of an embeddable still update the current
	/// table, but must not count as assignments to the audited embeddable.
	public static int[] assignedAttributesForMutationLog(SqmUpdateStatement<?> update, EntityPersister entity) {
		return assignedAttributes( update, entity, entity.getAuditMapping() != null );
	}

	private static int[] assignedAttributes(
			SqmUpdateStatement<?> sqmUpdate,
			EntityPersister entityDescriptor,
			boolean auditing
	) {
		final var positions = new BitSet();
		for ( var assignment : sqmUpdate.getSetClause().getAssignments() ) {
			final var target = assignment.getTargetPath();
			SqmPath<?> path = target;
			var lhs = path.getLhs();
			while ( lhs != null && lhs.getLhs() != null ) {
				path = lhs;
				lhs = path.getLhs();
			}
			final var attribute =
					entityDescriptor.findAttributeMapping( path.getNavigablePath().getLocalName() );
			if ( attribute == null || auditing && path != target && isNestedAuditExcluded( attribute, target ) ) {
				continue;
			}
			positions.set( attribute.getStateArrayPosition() );
		}
		return positions.stream().toArray();
	}

	private static boolean isNestedAuditExcluded(AttributeMapping attribute, SqmPath<?> path) {
		final var parts = path.getNavigablePath().getParts();
		// Skip the entity root and its top-level attribute.
		for ( int i = 2; i < parts.length; i++ ) {
			if ( !( attribute instanceof EmbeddableValuedModelPart embedded ) ) {
				return false;
			}
			final var mapping = embedded.getEmbeddableTypeDescriptor();
			attribute = mapping.findAttributeMapping( parts[i].getLocalName() );
			if ( attribute == null ) {
				return false;
			}
			if ( mapping.isAttributeAuditedExcluded( attribute.getStateArrayPosition() ) ) {
				return true;
			}
		}
		return false;
	}
}
