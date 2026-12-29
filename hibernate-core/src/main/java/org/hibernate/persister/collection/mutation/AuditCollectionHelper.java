package org.hibernate.persister.collection.mutation;

import java.util.ArrayList;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.ModelPart.JdbcValueConsumer;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.OneToManyCollectionPart;
import org.hibernate.persister.collection.mutation.CollectionAuditSupport.AuditCollectionChange;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.LogicalTableUpdate;
import org.hibernate.sql.ast.spi.model.TableUpdateStandard;
import org.hibernate.sql.ast.spi.model.builder.TableInsertBuilderStandard;
import org.hibernate.sql.ast.spi.model.builder.TableUpdateBuilderStandard;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.MutationType;
import org.hibernate.sql.spi.mutation.jdbc.JdbcMutationOperation;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;

import static org.hibernate.audit.AuditStrategy.VALIDITY;
import static org.hibernate.engine.jdbc.mutation.ParameterUsage.RESTRICT;
import static org.hibernate.engine.jdbc.mutation.ParameterUsage.SET;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.query.sqm.ComparisonOperator.EQUAL;
import static org.hibernate.query.sqm.ComparisonOperator.NOT_DISTINCT_FROM;
import static org.hibernate.sql.ast.spi.model.builder.ColumnValueBindingBuilder.createValueBinding;
import static org.hibernate.sql.model.internal.MutationOperationGroupFactory.singleOperation;

/**
 * Builds collection audit mutations and binds the values of each row.
 */
public final class AuditCollectionHelper {
	private final CollectionMutationTarget mutationTarget;
	private final SessionFactoryImplementor sessionFactory;
	private final CollectionTableMapping auditTableMapping;
	private final SelectableMapping changesetIdMapping;
	private final SelectableMapping modificationTypeMapping;
	@Nullable
	private final SelectableMapping transactionEndMapping;
	private final AuditStrategy auditStrategy;
	private final boolean useServerTransactionTimestamps;
	private final String changesetExpression;
	@Nullable
	private final boolean[] indexColumnIsSettable;
	private final boolean[] elementColumnIsSettable;

	@Nullable
	private MutationOperationGroup auditInsertOperationGroup;
	@Nullable
	private MutationOperationGroup transactionEndUpdateGroup;

	AuditCollectionHelper(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull SessionFactoryImplementor sessionFactory,
			@Nullable boolean[] indexColumnIsSettable,
			@Nonnull boolean[] elementColumnIsSettable,
			@Nonnull AuditMapping auditMapping) {
		this.mutationTarget = mutationTarget;
		this.sessionFactory = sessionFactory;
		this.indexColumnIsSettable = indexColumnIsSettable;
		this.elementColumnIsSettable = elementColumnIsSettable;
		final String collectionTableName = mutationTarget.getCollectionTableMapping().getTableName();
		// An update may end no rows for a new element, or several for a bag.
		this.auditTableMapping = CollectionTableMapping.auxiliary(
				mutationTarget.getCollectionTableMapping(),
				auditMapping.resolveTableName( collectionTableName )
		);
		this.changesetIdMapping = auditMapping.getChangesetIdMapping( collectionTableName );
		this.modificationTypeMapping = castNonNull( auditMapping.getModificationTypeMapping( collectionTableName ) );
		this.transactionEndMapping = auditMapping.getInvalidatingChangesetIdMapping( collectionTableName );
		this.auditStrategy = sessionFactory.getSessionFactoryOptions().getAuditStrategy();

		final var dialect = sessionFactory.getJdbcServices().getDialect();
		this.useServerTransactionTimestamps =
				sessionFactory.getChangesetCoordinator()
						.useServerTimestamp( dialect );
		this.changesetExpression = useServerTransactionTimestamps
				? TemporalPreservationGuard.currentInstantExpression(
						dialect,
						changesetIdMapping.getJdbcMapping(),
						sessionFactory.getSessionFactoryOptions().isTemporalPreservationEnabled(),
						"the changeset of " + collectionTableName
				)
				: "?";
	}

	@Nullable
	String getCurrentTimestampFunctionName() {
		return useServerTransactionTimestamps ? changesetExpression : null;
	}

	/**
	 * An indexed element collection identifies a slot by owner and index/key,
	 * independently of the value stored in that slot.
	 */
	public static boolean isIndexedElementCollection(PluralAttributeMapping attributeMapping) {
		final var indexDescriptor = attributeMapping.getIndexDescriptor();
		if ( indexDescriptor == null
				|| attributeMapping.getIndexMetadata().getIndexPropertyName() != null
				|| attributeMapping.getCollectionDescriptor().getElementType().isAssociationType() ) {
			return false;
		}
		for ( int i = 0; i < indexDescriptor.getJdbcTypeCount(); i++ ) {
			if ( indexDescriptor.getSelectable( i ).isFormula() ) {
				return false;
			}
		}
		return true;
	}

	public static boolean elementIdentifiesRow(@Nonnull PluralAttributeMapping attribute) {
		return attribute.getIdentifierDescriptor() == null && !isIndexedElementCollection( attribute );
	}

	/**
	 * Visit the identifier or index columns written to the audit table.
	 * A derived {@code @MapKey} belongs to the element and has no column here.
	 */
	public static void forEachIdentifierOrIndex(
			@Nonnull PluralAttributeMapping attribute,
			@Nonnull SelectableConsumer consumer
	) {
		final var identifier = attribute.getIdentifierDescriptor();
		if ( identifier != null ) {
			identifier.forEachSelectable( consumer );
		}
		else if ( attribute.getIndexDescriptor() != null ) {
			attribute.getIndexDescriptor().forEachInsertable( consumer );
		}
	}

	@Nullable
	MutationOperationGroup getAuditInsertOperationGroup() {
		if ( auditInsertOperationGroup == null ) {
			auditInsertOperationGroup = buildAuditInsertOperationGroup();
		}
		return auditInsertOperationGroup;
	}

	@Nullable
	MutationOperationGroup getTransactionEndUpdateGroup() {
		if ( transactionEndUpdateGroup == null && auditStrategy == VALIDITY && transactionEndMapping != null ) {
			transactionEndUpdateGroup = buildTransactionEndUpdateGroup();
		}
		return transactionEndUpdateGroup;
	}

	@Nullable
	private MutationOperationGroup buildAuditInsertOperationGroup() {
		final var insertBuilder =
				new TableInsertBuilderStandard( mutationTarget, auditTableMapping, sessionFactory );
		applyAuditInsertDetails( insertBuilder );
		final var tableInsert = insertBuilder.buildMutation();
		final var operation = tableInsert.createMutationOperation( null, sessionFactory );
		return operation == null ? null : singleOperation( MutationType.INSERT, mutationTarget, operation );
	}

	private void applyAuditInsertDetails(@Nonnull TableInsertBuilderStandard insertBuilder) {
		final var attributeMapping = mutationTarget.getTargetPart();
		attributeMapping.getKeyDescriptor().getKeyPart().forEachSelectable( insertBuilder );
		forEachIdentifierOrIndex( attributeMapping, insertBuilder );

		final var elementDescriptor = attributeMapping.getElementDescriptor();
		if ( elementDescriptor instanceof OneToManyCollectionPart oneToMany ) {
			// For @OneToMany @JoinColumn, the middle audit table stores the child entity's ID,
			// not the FK columns (which are the element's selectables for OneToManyCollectionPart)
			oneToMany.getAssociatedEntityMappingType().getIdentifierMapping().forEachInsertable( insertBuilder );
		}
		else {
			elementDescriptor.forEachInsertable( insertBuilder );
		}

		insertBuilder.addValueColumn( changesetExpression, changesetIdMapping );
		insertBuilder.addValueColumn( "?", modificationTypeMapping );
	}

	@Nullable
	private MutationOperationGroup buildTransactionEndUpdateGroup() {
		final var updateBuilder =
				new TableUpdateBuilderStandard<JdbcMutationOperation>( mutationTarget, auditTableMapping, sessionFactory );
		final var attributeMapping = mutationTarget.getTargetPart();

		updateBuilder.addValueColumn( changesetExpression, transactionEndMapping );

		// Match the same owner, identifier and index columns as the insert.
		final SelectableConsumer restrict = (index, column) -> updateBuilder.addKeyRestrictionBinding( column );
		attributeMapping.getKeyDescriptor().getKeyPart().forEachSelectable( restrict );
		forEachIdentifierOrIndex( attributeMapping, restrict );

		// WHERE REVEND IS NULL
		final var revEndColumnRef = new ColumnReference(
				updateBuilder.getMutatingTable(), transactionEndMapping );
		updateBuilder.addNonKeyRestriction( ColumnValueBinding.nullValue( revEndColumnRef, transactionEndMapping ) );

		final var tableUpdate = buildUpdateWithElementRestrictions( updateBuilder, attributeMapping );
		final var operation = tableUpdate.createMutationOperation( null, sessionFactory );
		return operation == null ? null : singleOperation( MutationType.UPDATE, mutationTarget, operation );
	}

	@Nonnull
	private static LogicalTableUpdate<JdbcMutationOperation> buildUpdateWithElementRestrictions(
			@Nonnull TableUpdateBuilderStandard<JdbcMutationOperation> updateBuilder,
			@Nonnull PluralAttributeMapping attribute
	) {
		final var element = attribute.getElementDescriptor();
		if ( element instanceof OneToManyCollectionPart oneToMany ) {
			oneToMany.getAssociatedEntityMappingType()
					.getIdentifierMapping()
					.forEachSelectable( (index, selectable) -> updateBuilder.addKeyRestrictionBinding( selectable ) );
			return updateBuilder.buildMutation();
		}

		final var update = updateBuilder.buildMutation();
		if ( !elementIdentifiesRow( attribute ) ) {
			return update;
		}

		// A field of an element may be nullable or require a dialect-specific comparison.
		final var restrictions = new Junction();
		final var parameters = new ArrayList<ColumnValueParameter>();
		element.forEachInsertable( (index, selectable) -> {
			final var binding = createValueBinding(
					"?",
					selectable,
					updateBuilder.getMutatingTable(),
					RESTRICT,
					parameters::add
			);
			restrictions.add( new ComparisonPredicate(
					binding.getColumnReference(),
					selectable.isNullable() ? NOT_DISTINCT_FROM : EQUAL,
					binding.getValueExpression()
			) );
		} );
		return restrictions.isEmpty() ? update : new TableUpdateStandard(
				(TableUpdateStandard) update,
				update.getValueBindings(),
				update.getKeyBindings(),
				restrictions,
				parameters
		);
	}

	void bindInsertValues(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull AuditCollectionChange change,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull JdbcValueBindings bindings
	) {
		if ( key == null ) {
			throw new IllegalArgumentException( "null key for collection: " + mutationTarget.getRolePath() );
		}
		decomposeRowValues( collection, key, change, session, bindings, SET );
		bindChangesetId( changesetIdMapping, session, bindings );
		bindings.bindValue(
				change.modificationType(),
				auditTableMapping.getTableName(),
				modificationTypeMapping.getSelectionExpression(),
				SET
		);
	}

	void bindTransactionEndValues(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull AuditCollectionChange change,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull JdbcValueBindings bindings
	) {
		bindChangesetId( castNonNull( transactionEndMapping ), session, bindings );
		decomposeRowValues( collection, key, change, session, bindings, RESTRICT );
	}

	private void bindChangesetId(
			@Nonnull SelectableMapping column,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull JdbcValueBindings bindings
	) {
		if ( !useServerTransactionTimestamps ) {
			bindings.bindValue(
					session.getCurrentChangesetIdentifier(),
					auditTableMapping.getTableName(),
					column.getSelectionExpression(),
					SET
			);
		}
	}

	/**
	 * Bind all row values for inserts, or just the row identity for validity updates.
	 */
	private void decomposeRowValues(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull AuditCollectionChange change,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull JdbcValueBindings bindings,
			@Nonnull ParameterUsage usage
	) {
		final var attribute = mutationTarget.getTargetPart();
		final var entry = change.rawEntry();
		final JdbcValueConsumer bind = (index, value, column) -> {
			if ( !column.isFormula() ) {
				bindings.bindValue( value, auditTableMapping.getTableName(), column.getSelectionExpression(), usage );
			}
		};
		attribute.getKeyDescriptor().getKeyPart().decompose( key, bind, session );

		final var identifier = attribute.getIdentifierDescriptor();
		if ( identifier != null ) {
			// A deletion carries the original row id in the snapshot entry.
			final var id = entry instanceof Map.Entry<?, ?> pair
					? pair.getKey()
					: collection.getIdentifier( entry, change.position() );
			identifier.decompose( id, bind, session );
		}
		else if ( attribute.getIndexDescriptor() != null ) {
			attribute.getIndexDescriptor().decompose(
					collection.getIndex( entry, change.position(), attribute.getCollectionDescriptor() ),
					settableColumns( castNonNull( indexColumnIsSettable ), bind ),
					session
			);
		}

		if ( usage == SET || elementIdentifiesRow( attribute ) ) {
			attribute.getElementDescriptor().decompose(
					entry instanceof Map.Entry<?, ?> pair ? pair.getValue() : collection.getElement( entry ),
					settableColumns( elementColumnIsSettable, bind ),
					session
			);
		}
	}

	@Nonnull
	private static JdbcValueConsumer settableColumns(@Nonnull boolean[] settable, @Nonnull JdbcValueConsumer bind) {
		return (index, value, column) -> {
			if ( settable[index] ) {
				bind.consume( index, value, column );
			}
		};
	}
}
