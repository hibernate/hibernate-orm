package org.hibernate.envers.internal.synchronization.work;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.envers.RevisionType;
import org.hibernate.envers.boot.internal.EnversService;
import org.hibernate.envers.internal.entities.EntityConfiguration;
import org.hibernate.envers.internal.entities.mapper.PropertyMapper;

import java.util.HashMap;
import java.util.Map;

/**
 * @author Adam Warski (adam at warski dot org)
 * @author Michal Skowronek (mskowr at o2 dot pl)
 */
public class CollectionChangeWorkUnit extends AbstractAuditWorkUnit implements AuditWorkUnit {
	private Object entity;
	private final String collectionPropertyName;
	private final Map<String, Object> data = new HashMap<>();
	// Keep accumulated collection flags separate from the generated entity data.
	private Map<String, Object> mergedCollectionModifiedFlags;

	public CollectionChangeWorkUnit(
			SharedSessionContractImplementor session,
			String entityName,
			String collectionPropertyName,
			EnversService enversService,
			Object id,
			Object entity) {
		super( session, entityName, enversService, id, RevisionType.MOD );

		this.entity = entity;
		this.collectionPropertyName = collectionPropertyName;
	}

	@Override
	public boolean containsWork() {
		return true;
	}

	@Override
	public Map<String, Object> generateData(Object revisionData) {
		fillDataWithId( data, revisionData );
		final Map<String, Object> preGenerateData = new HashMap<>( data );

		final EntityConfiguration entityConfig = enversService.getEntitiesConfigurations().get( getEntityName() );
		final PropertyMapper propertyMapper = entityConfig.getPropertyMapper();
		// HHH-7681 - Use entity as 'oldObj' so fake bidirectional non-insertable fields are tracked properly.
		propertyMapper.mapToMapFromEntity( sessionImplementor, data, entity, entity );
		propertyMapper.mapModifiedFlagsToMapFromEntity( sessionImplementor, data, entity, entity );
		mergeCollectionModifiedData( data );

		data.putAll( preGenerateData );
		return data;
	}

	public void mergeCollectionModifiedData(Map<String, Object> data) {
		final Map<String, Object> flags = new HashMap<>();
		enversService.getEntitiesConfigurations().get( getEntityName() ).getPropertyMapper().mapModifiedFlagsToMapForCollectionChange(
				collectionPropertyName,
				flags
		);
		if ( mergedCollectionModifiedFlags != null ) {
			mergedCollectionModifiedFlags.forEach( (name, value) -> mergeModifiedFlag( flags, name, value ) );
		}
		flags.forEach( (name, value) -> mergeModifiedFlag( data, name, value ) );
	}

	private static void mergeModifiedFlag(Map<String, Object> flags, String name, Object value) {
		if ( Boolean.TRUE.equals( value ) ) {
			flags.put( name, true );
		}
		else {
			flags.putIfAbsent( name, value );
		}
	}

	@Override
	public AuditWorkUnit merge(AddWorkUnit second) {
		return second;
	}

	@Override
	public AuditWorkUnit merge(ModWorkUnit second) {
		return second.merge( this );
	}

	@Override
	public AuditWorkUnit merge(DelWorkUnit second) {
		return second;
	}

	@Override
	public AuditWorkUnit merge(CollectionChangeWorkUnit second) {
		if ( mergedCollectionModifiedFlags == null ) {
			mergedCollectionModifiedFlags = new HashMap<>();
		}
		second.mergeCollectionModifiedData( mergedCollectionModifiedFlags );
		return this;
	}

	@Override
	public AuditWorkUnit merge(FakeBidirectionalRelationWorkUnit second) {
		return second;
	}

	@Override
	public AuditWorkUnit dispatch(WorkUnitMergeVisitor first) {
		return first.merge( this );
	}
}
