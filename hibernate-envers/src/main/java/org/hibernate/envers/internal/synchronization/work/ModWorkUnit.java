package org.hibernate.envers.internal.synchronization.work;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.envers.RevisionType;
import org.hibernate.envers.boot.internal.EnversService;
import org.hibernate.persister.entity.EntityPersister;

import java.util.HashMap;
import java.util.Map;

/**
 * @author Adam Warski (adam at warski dot org)
 */
public class ModWorkUnit extends AbstractAuditWorkUnit implements AuditWorkUnit {
	private final Map<String, Object> data;
	private final boolean changes;
	private Map<String, Object> collectionModifiedFlags;

	private final EntityPersister entityPersister;
	private final Object[] oldState;
	private final Object[] newState;

	public ModWorkUnit(
			SharedSessionContractImplementor sessionImplementor,
			String entityName,
			EnversService enversService,
			Object id,
			EntityPersister entityPersister,
			Object[] newState,
			Object[] oldState) {
		super( sessionImplementor, entityName, enversService, id, RevisionType.MOD );

		this.entityPersister = entityPersister;
		this.oldState = oldState;
		this.newState = newState;
		this.data = new HashMap<>();
		this.changes = enversService.getEntitiesConfigurations().get( getEntityName() ).getPropertyMapper().map(
				sessionImplementor,
				data,
				entityPersister.getPropertyNames(),
				newState,
				oldState
		);
	}

	public Map<String, Object> getData() {
		return data;
	}

	@Override
	public boolean containsWork() {
		return changes;
	}

	@Override
	public Map<String, Object> generateData(Object revisionData) {
		fillDataWithId( data, revisionData );

		return data;
	}

	@Override
	public AuditWorkUnit merge(AddWorkUnit second) {
		return this;
	}

	@Override
	public AuditWorkUnit merge(ModWorkUnit second) {
		// In case of multiple subsequent flushes within single transaction, modification flags need to be
		// recalculated against initial and final state of the given entity.
		final ModWorkUnit result = new ModWorkUnit(
				second.sessionImplementor,
				second.getEntityName(),
				second.enversService,
				second.id,
				second.entityPersister,
				second.newState,
				this.oldState
		);
		// Collection change events are not necessarily reflected in the entity state arrays.
		result.mergeCollectionModifiedFlags( collectionModifiedFlags );
		result.mergeCollectionModifiedFlags( second.collectionModifiedFlags );
		return result;
	}

	@Override
	public AuditWorkUnit merge(DelWorkUnit second) {
		return second;
	}

	@Override
	public AuditWorkUnit merge(CollectionChangeWorkUnit second) {
		final Map<String, Object> flags = new HashMap<>();
		second.mergeCollectionModifiedData( flags );
		mergeCollectionModifiedFlags( flags );
		return this;
	}

	private void mergeCollectionModifiedFlags(Map<String, Object> flags) {
		if ( flags != null ) {
			for ( var entry : flags.entrySet() ) {
				if ( Boolean.TRUE.equals( entry.getValue() ) ) {
					if ( collectionModifiedFlags == null ) {
						collectionModifiedFlags = new HashMap<>();
					}
					collectionModifiedFlags.put( entry.getKey(), true );
					data.put( entry.getKey(), true );
				}
			}
		}
	}

	@Override
	public AuditWorkUnit merge(FakeBidirectionalRelationWorkUnit second) {
		return FakeBidirectionalRelationWorkUnit.merge( second, this, second.getNestedWorkUnit() );
	}

	@Override
	public AuditWorkUnit dispatch(WorkUnitMergeVisitor first) {
		return first.merge( this );
	}
}
