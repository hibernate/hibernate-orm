package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.audit.AuditException;
import org.hibernate.audit.ModificationType;
import org.hibernate.engine.jdbc.batch.internal.BasicBatchKey;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.TableMutation;
import org.hibernate.sql.ast.spi.model.builder.TableUpdateBuilderStandard;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.MutationType;
import org.hibernate.sql.spi.mutation.TableMapping;
import org.hibernate.type.ComponentType;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;

/// Writes the audit rows of an entity to its audit log tables.
///
/// An audit row is a copy of a current row of the entity, with the changeset
/// which wrote it and the kind of modification. Every table of the entity has
/// an audit log table, and each changeset which modifies the entity writes one
/// row to each of them.
///
/// The rows are written when the transaction completes, once the current rows
/// have their final state for the changeset. The current rows of an entity no
/// longer exist when its removal is recorded, and they held nothing which its
/// previous audit rows do not, so the rows which record a removal are copies
/// of those.
///
/// @implSpec Used by both [graph][org.hibernate.action.queue.spi.QueueType#GRAPH] and
/// [legacy][org.hibernate.action.queue.spi.QueueType#LEGACY] action-queue paths,
/// and by stateless sessions.
///
/// @author Steve Ebersole
/// @author Gavin King
/// @since 8.0
@Internal
public class EntityAuditSupport extends AbstractAuxiliaryRowWriter {

	/// An audit log table, with the name of the table whose rows it records.
	private record AuditTable(String currentTableName, EntityTableMapping mapping) {
	}

	private final AuditMapping auditMapping;
	private final List<AuditTable> auditTables = new ArrayList<>();
	/// Locates the latest audit row of an instance in each audit log table.
	private final RowLocator rowLocator;
	/// An entity change carries no entity state, so the key columns which an
	/// audit log table copies are not compared.
	private final RowLocation rowLocation;
	private final boolean[] auditedPropertyMask;
	private final BitSet partiallyAudited = new BitSet();
	/// The function which yields the changeset identifier, if it is a timestamp
	/// taken from the database, and so not bound as a parameter.
	@Nullable
	private final String currentTimestampFunctionName;
	private final BasicBatchKey copyBatchKey;
	private final BasicBatchKey removalBatchKey;
	/// Copies the current rows.
	private final MutationOperationGroup copyGroup;
	/// Copies the previous audit rows, to record a removal.
	private final MutationOperationGroup removalGroup;
	/// Ends the previous audit rows, for the validity audit strategy.
	@Nullable
	private final MutationOperationGroup endGroup;

	public EntityAuditSupport(
			@Nonnull EntityPersister entityPersister,
			@Nonnull SessionFactoryImplementor factory) {
		super( entityPersister, factory );
		final var auditMapping = entityPersister.getAuditMapping();
		if ( auditMapping == null ) {
			throw new MappingException( "No audit mapping available for " + entityPersister.getEntityName() );
		}
		this.auditMapping = auditMapping;
		for ( var currentTable : entityPersister.getTableMappings() ) {
			if ( !currentTable.isInverse() ) {
				final String currentTableName = currentTable.getTableName();
				auditTables.add( new AuditTable( currentTableName,
						createAuxiliaryTableMapping( currentTable,
								auditMapping.resolveTableName( currentTableName ) ) ) );
			}
		}
		rowLocator = entityPersister.getRowLocator();
		rowLocation = rowLocator.unknownLocation();
		auditedPropertyMask = new boolean[entityPersister.getPropertySpan()];
		for ( int i = 0; i < auditedPropertyMask.length; i++ ) {
			auditedPropertyMask[i] = auditMapping.isAttributeIncluded( entityPersister.getAttributeMapping( i ) );
			if ( auditedPropertyMask[i]
					&& entityPersister.getPropertyTypes()[i] instanceof ComponentType
					&& entityPersister.getAttributeMapping( i ) instanceof EmbeddableValuedModelPart embedded
					&& hasExcludedAttributes( embedded.getEmbeddableTypeDescriptor() ) ) {
				partiallyAudited.set( i );
			}
		}
		final var dialect = factory.getJdbcServices().getDialect();
		currentTimestampFunctionName = factory.getChangesetCoordinator().useServerTimestamp( dialect )
				? TemporalPreservationGuard.currentInstantExpression(
						dialect,
						auditMapping.getJdbcMapping(),
						factory.getSessionFactoryOptions().isTemporalPreservationEnabled(),
						"the changeset of " + entityPersister.getEntityName()
				)
				: null;
		final String entityName = entityPersister.getEntityName();
		copyBatchKey = new BasicBatchKey( entityName + "#AUDIT_COPY" );
		removalBatchKey = new BasicBatchKey( entityName + "#AUDIT_REMOVAL" );
		copyGroup = buildCopyGroup( false );
		removalGroup = buildCopyGroup( true );
		endGroup = buildEndGroup();
	}

	/// The function which yields the changeset identifier, if it is a timestamp
	/// taken from the database, and so not bound as a parameter.
	@Nullable
	public String getCurrentTimestampFunctionName() {
		return currentTimestampFunctionName;
	}

	private boolean hasExcludedAttributes(EmbeddableMappingType mapping) {
		for ( int i = 0; i < mapping.getNumberOfAttributeMappings(); i++ ) {
			if ( !auditMapping.isAttributeIncluded( mapping.getAttributeMapping( i ) )
					|| mapping.getAttributeMapping( i ) instanceof EmbeddableValuedModelPart nested
							&& hasExcludedAttributes( nested.getEmbeddableTypeDescriptor() ) ) {
				return true;
			}
		}
		return false;
	}

	/// Whether an update which modified the given attributes must be recorded.
	/// An update which modified only attributes excluded from auditing is not.
	public boolean isAuditedUpdate(
			@Nullable int[] dirtyAttributeIndexes,
			boolean hasDirtyCollection,
			@Nullable Object[] previousState,
			Object[] state,
			SharedSessionContractImplementor session
	) {
		if ( dirtyAttributeIndexes == null || dirtyAttributeIndexes.length == 0 || hasDirtyCollection ) {
			return true;
		}
		for ( int dirtyIndex : dirtyAttributeIndexes ) {
			if ( !auditedPropertyMask[dirtyIndex] ) {
				continue;
			}
			if ( !partiallyAudited.get( dirtyIndex )
					|| previousState == null
					|| previousState[dirtyIndex] == UNFETCHED_PROPERTY
					|| state[dirtyIndex] == UNFETCHED_PROPERTY
					|| isAuditedChange(
							(ComponentType) entityPersister().getPropertyTypes()[dirtyIndex],
							previousState[dirtyIndex],
							state[dirtyIndex],
							session
					) ) {
				return true;
			}
		}
		return false;
	}

	// Dirty checking identifies the whole embedded attribute. Compare its audited
	// members with the snapshot to distinguish changes to excluded members alone.
	private boolean isAuditedChange(
			ComponentType component,
			Object previous,
			Object current,
			SharedSessionContractImplementor session
	) {
		final var mapping = component.mappingModelPart().getEmbeddableTypeDescriptor();
		final var types = component.getSubtypes();
		final int attributeCount = mapping.getNumberOfAttributeMappings();
		for ( int i = 0; i < types.length; i++ ) {
			// The discriminator of a polymorphic component follows its attributes and is always audited.
			if ( i == attributeCount || auditMapping.isAttributeIncluded( mapping.getAttributeMapping( i ) ) ) {
				final var oldValue = component.getPropertyValue( previous, i );
				final var newValue = component.getPropertyValue( current, i );
				if ( types[i] instanceof ComponentType nested
						? isAuditedChange( nested, oldValue, newValue, session )
						: types[i].isDirty( oldValue, newValue, session ) ) {
					return true;
				}
			}
		}
		return false;
	}

	/// Writes the audit rows which record the net modification of an entity by
	/// the current changeset, when the transaction completes.
	public void writeModification(
			@Nonnull Object id,
			@Nonnull ModificationType modificationType,
			@Nonnull SharedSessionContractImplementor session) {
		final Object changesetId = currentTimestampFunctionName == null ? session.getCurrentChangesetIdentifier() : null;
		endPreviousRows( id, modificationType, changesetId, session );
		final boolean removal = modificationType == ModificationType.DEL;
		execute( removal ? removalGroup : copyGroup, removal ? removalBatchKey : copyBatchKey, session, bindings -> {
			for ( var auditTable : auditTables ) {
				final String tableName = auditTable.mapping.getTableName();
				bindChangesetId( changesetId, bindings, tableName,
						auditMapping.getChangesetIdMapping( auditTable.currentTableName ) );
				final var modificationTypeMapping =
						auditMapping.getModificationTypeMapping( auditTable.currentTableName );
				if ( modificationTypeMapping != null ) {
					bindings.bindValue( modificationType, tableName,
							modificationTypeMapping.getSelectionExpression(), ParameterUsage.SET );
				}
				bindKey( id, bindings, auditTable.mapping, session );
			}
		} );
	}

	/// With the validity audit strategy, marks the previous audit rows of the
	/// entity as invalidated by the current changeset. This must precede the
	/// copy of the new audit rows, which are themselves not yet invalidated.
	private void endPreviousRows(
			Object id, ModificationType modificationType, @Nullable Object changesetId,
			SharedSessionContractImplementor session) {
		if ( endGroup != null ) {
			final String entityName = entityPersister().getEntityName();
			// executed at once, so that the outcome of each statement is checked
			execute( endGroup, null, session,
					bindings -> {
						for ( var auditTable : auditTables ) {
							final var invalidatingMapping =
									auditMapping.getInvalidatingChangesetIdMapping( auditTable.currentTableName );
							if ( invalidatingMapping != null ) {
								bindChangesetId( changesetId, bindings, auditTable.mapping.getTableName(),
										invalidatingMapping );
								bindKey( id, bindings, auditTable.mapping, session );
							}
						}
						rowLocator.bindRestrictions( rowLocation, bindings, endGroup::getOperation, session );
					},
					(statementDetails, affectedRowCount, batchPosition) ->
							verifyTransactionEndOutcome( affectedRowCount, modificationType, entityName, id )
			);
		}
	}

	private void bindChangesetId(
			@Nullable Object changesetId, JdbcValueBindings bindings, String tableName, SelectableMapping mapping) {
		if ( currentTimestampFunctionName == null ) {
			bindings.bindValue( changesetId, tableName, mapping.getSelectionExpression(), ParameterUsage.SET );
		}
	}

	public static boolean verifyTransactionEndOutcome(
			int affectedRowCount,
			@Nonnull ModificationType modificationType,
			@Nonnull String entityName,
			@Nonnull Object id) {
		if ( affectedRowCount > 1
				|| affectedRowCount == 0 && modificationType != ModificationType.ADD ) {
			throw new AuditException(
					"Cannot update previous revision for entity "
							+ entityName + " and id " + id
							+ " (" + affectedRowCount + " rows modified)."
			);
		}
		return true;
	}

	/// @param previous whether the previous audit rows are copied, instead of the current rows
	private MutationOperationGroup buildCopyGroup(boolean previous) {
		final List<TableMutation<?>> mutations = new ArrayList<>( auditTables.size() );
		for ( var auditTable : auditTables ) {
			final String currentTableName = auditTable.currentTableName;
			final var copiedColumns = auditMapping.getCopiedColumns( currentTableName );
			final var changesetIdMapping = auditMapping.getChangesetIdMapping( currentTableName );
			final Function<MutatingTableReference, List<ColumnValueBinding>> assignments = target -> {
				final List<ColumnValueBinding> bindings = new ArrayList<>( 2 );
				bindings.add( changesetIdBinding( target, changesetIdMapping ) );
				final var modificationTypeMapping =
						auditMapping.getModificationTypeMapping( currentTableName );
				if ( modificationTypeMapping != null ) {
					bindings.add( parameterBinding( target, modificationTypeMapping ) );
				}
				return bindings;
			};
			mutations.add( previous
					// the previous audit row is the one written by the latest changeset
					? createCopyOfLastRow( auditTable.mapping, copiedColumns,
							changesetIdMapping.getSelectionExpression(), assignments )
					: createCopy( auditTable.mapping, currentTableMapping( currentTableName ),
							copiedColumns, assignments ) );
		}
		return createOperationGroup( MutationType.INSERT, mutations );
	}

	private EntityTableMapping currentTableMapping(String tableName) {
		for ( var currentTable : entityPersister().getTableMappings() ) {
			if ( currentTable.getTableName().equals( tableName ) ) {
				return currentTable;
			}
		}
		throw new MappingException( "Unable to resolve table mapping for " + tableName );
	}

	private ColumnValueBinding changesetIdBinding(MutatingTableReference target, SelectableMapping mapping) {
		return currentTimestampFunctionName == null
				? parameterBinding( target, mapping )
				: new ColumnValueBinding(
						new ColumnReference( target, mapping ),
						mapping,
						new SelfRenderingSqlFragmentExpression( currentTimestampFunctionName, mapping.getJdbcMapping() )
				);
	}

	private static ColumnValueBinding parameterBinding(MutatingTableReference target, SelectableMapping mapping) {
		final var column = new ColumnReference( target, mapping );
		return new ColumnValueBinding( column, mapping, new ColumnValueParameter( column, ParameterUsage.SET, mapping ) );
	}

	@Nullable
	private MutationOperationGroup buildEndGroup() {
		final Map<String, TableUpdateBuilderStandard<MutationOperation>> builders = new LinkedHashMap<>();
		for ( var auditTable : auditTables ) {
			final var invalidatingMapping =
					auditMapping.getInvalidatingChangesetIdMapping( auditTable.currentTableName );
			if ( invalidatingMapping != null ) {
				final var builder =
						new TableUpdateBuilderStandard<>( entityPersister(), auditTable.mapping, factory() );
				builder.addColumnAssignment( invalidatingMapping,
						currentTimestampFunctionName == null ? "?" : currentTimestampFunctionName );
				auditTable.mapping.getKeyMapping()
						.forEachKeyColumn( (position, key) -> builder.addKeyRestrictionBinding( key ) );
				builders.put( auditTable.mapping.getTableName(), builder );
			}
		}
		if ( builders.isEmpty() ) {
			return null;
		}
		else {
			// only the audit row which is not yet invalidated
			rowLocator.applyRestrictions( builders::get, rowLocation, TableMapping::getUpdateDetails );
			final List<TableMutation<?>> mutations = new ArrayList<>( builders.size() );
			for ( var builder : builders.values() ) {
				mutations.add( builder.buildMutation() );
			}
			return createOperationGroup( MutationType.UPDATE, mutations );
		}
	}
}
