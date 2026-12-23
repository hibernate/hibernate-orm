package org.hibernate.sql.results.graph.entity.internal;

import java.util.HashSet;
import java.util.Set;

import org.hibernate.engine.spi.EntityUniqueKey;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import jakarta.annotation.Nullable;

import static org.hibernate.metamodel.mapping.internal.CurrentState.keyChangesetId;
import static org.hibernate.internal.log.LoggingHelper.toLoggableString;

/**
 * @author Andrea Boriero
 */
public class EntitySelectFetchByUniqueKeyInitializer
		extends EntitySelectFetchInitializer<EntitySelectFetchInitializer.EntitySelectFetchInitializerData> {
	private final ToOneAttributeMapping fetchedAttribute;

	private static final class UniqueKeyData extends EntitySelectFetchInitializerData {
		// Misses belong to this result, not to the query plan or session.
		private @Nullable Set<EntityUniqueKey> missingUniqueKeys;

		private UniqueKeyData(
				EntitySelectFetchByUniqueKeyInitializer initializer,
				RowProcessingState rowProcessingState) {
			super( initializer, rowProcessingState );
		}
	}

	public EntitySelectFetchByUniqueKeyInitializer(
			InitializerParent<?> parent,
			ToOneAttributeMapping fetchedAttribute,
			NavigablePath fetchedNavigable,
			EntityPersister concreteDescriptor,
			DomainResult<?> keyResult,
			boolean affectedByFilter,
			FetchOptions fetchOptions,
			AssemblerCreationState creationState) {
		super( parent, fetchedAttribute, fetchedNavigable, concreteDescriptor, keyResult, affectedByFilter,
				fetchOptions, creationState );
		this.fetchedAttribute = fetchedAttribute;
	}

	@Override
	protected EntitySelectFetchInitializerData createInitializerData(RowProcessingState rowProcessingState) {
		return new UniqueKeyData( this, rowProcessingState );
	}

	@Override
	protected void initialize(EntitySelectFetchInitializerData data) {
		final var uniqueKeyData = (UniqueKeyData) data;
		final var rowProcessingState = data.getRowProcessingState();
		final var processingState = rowProcessingState.getJdbcValuesSourceProcessingState();
		final var session = processingState.getSession();
		final var persistenceContext = session.getPersistenceContextInternal();
		if ( !(keyAssembler instanceof RestrictedForeignKeyResult.Assembler<?>)
				&& ( fetchedAttribute.hasAssociationSqlRestriction()
						|| fetchedAttribute.isAffectedByAssociationFilters( session.getLoadQueryInfluencers() ) ) ) {
			uniqueKeyData.missingUniqueKeys = null;
			// The owner SQL could not apply the association restrictions, so the key is not
			// resolved by the persistence context, but loaded through the association.
			final Object instance = withFetchOptions( session,
					() -> fetchedAttribute.loadAssociationTarget( data.entityIdentifier, processingState ) );
			// The physical key is kept in any case, so that a filtered null does not erase the reference.
			data.setInstance( instance == null ? null : persistenceContext.proxyFor( instance ) );
			return;
		}
		final String entityName = concreteDescriptor.getEntityName();
		final String uniqueKeyPropertyName = fetchedAttribute.getReferencedPropertyName();

		final var entityUniqueKey =
				new EntityUniqueKey(
						entityName,
						uniqueKeyPropertyName,
						data.entityIdentifier,
						concreteDescriptor.getPropertyType( uniqueKeyPropertyName ),
						keyChangesetId( session, concreteDescriptor ),
						session.getFactory()
				);
		data.setInstance( persistenceContext.getEntity( entityUniqueKey ) );
		if ( data.getInstance() == null ) {
			final boolean rememberMissing = fetchedAttribute.getCardinality() == ToOneAttributeMapping.Cardinality.ONE_TO_ONE
					&& fetchedAttribute.isOptional()
					&& !rowProcessingState.unwrap().isScrollResult()
					&& !rowProcessingState.hasCallbackActions()
					&& !(keyAssembler instanceof RestrictedForeignKeyResult.Assembler<?>)
					&& !fetchedAttribute.isAffectedByRestrictions( session.getLoadQueryInfluencers() );
			// Repeated rows of an ordinary result can reference the same missing inverse association.
			if ( rememberMissing && uniqueKeyData.missingUniqueKeys != null
					&& uniqueKeyData.missingUniqueKeys.contains( entityUniqueKey ) ) {
				checkNotFound( data );
				return;
			}
			if ( !rememberMissing ) {
				uniqueKeyData.missingUniqueKeys = null;
			}
			final Object instance =
					withFetchOptions(
							session,
							() -> concreteDescriptor.loadByUniqueKey(
									uniqueKeyPropertyName,
									data.entityIdentifier, session
							)
					);
			data.setInstance( instance );
			if ( instance == null ) {
				checkNotFound( data );
				if ( rememberMissing ) {
					if ( uniqueKeyData.missingUniqueKeys == null ) {
						uniqueKeyData.missingUniqueKeys = new HashSet<>();
					}
					uniqueKeyData.missingUniqueKeys.add( entityUniqueKey );
				}
			}
			// If the entity was not in the persistence context but was found now,
			// then add it to the persistence context
			persistenceContext.addEntity( entityUniqueKey, instance );
		}
		if ( data.getInstance() != null ) {
			if ( uniqueKeyData.missingUniqueKeys != null ) {
				uniqueKeyData.missingUniqueKeys.remove( entityUniqueKey );
			}
			data.setInstance( persistenceContext.proxyFor( data.getInstance() ) );
		}
	}

	@Override
	public String toString() {
		return "EntitySelectFetchByUniqueKeyInitializer("
				+ toLoggableString( getNavigablePath() ) + ")";
	}
}
