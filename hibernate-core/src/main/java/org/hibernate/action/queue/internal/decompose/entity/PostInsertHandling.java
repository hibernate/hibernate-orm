package org.hibernate.action.queue.internal.decompose.entity;

import org.hibernate.action.queue.spi.decompose.entity.InsertCacheHandling;

import jakarta.annotation.Nullable;
import org.hibernate.AssertionFailure;
import org.hibernate.action.internal.AbstractEntityInsertAction;
import org.hibernate.action.internal.DelayableEntityInsertAction;
import org.hibernate.action.internal.EntityInsertAction;
import org.hibernate.action.queue.spi.bind.GeneratedValuesCollector;
import org.hibernate.action.queue.spi.bind.PostExecutionCallback;
import org.hibernate.id.IdentifierGenerationException;
import org.hibernate.engine.internal.Versioning;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.generator.values.GeneratedValues;
import org.hibernate.persister.entity.EntityPersister;

/// Post-execution callback for entity insert actions.
///
/// This handles all the finalization work that needs to happen after all table
/// `INSERT`s for the entity have been executed, including:
///
/// See [ - Processing database-generated values (IDs, timestamps, versions, etc.)].
/// See [ - Updating EntityEntry state (postInsert, postUpdate)].
/// See [ - Registering the inserted key in the persistence context].
/// See [ - Adding collections by key to the persistence context].
/// See [ - Caching the entity (if caching is enabled)].
/// See [ - Natural ID post-save notifications].
/// See [ - Firing POST_INSERT event listeners].
/// See [ - Updating statistics].
/// See [ - Marking the action as executed].
///
/// See [EntityInsertAction].
/// See [DelayableEntityInsertAction].
/// See [GeneratedValuesCollector].
///
/// @author Steve Ebersole
public class PostInsertHandling implements PostExecutionCallback {
	private final AbstractEntityInsertAction action;
	private final GeneratedValuesCollector generatedValuesCollector;
	private final InsertCacheHandling.CacheInsert cacheInsert;
	private Object identifier;
	private boolean identifierResolved;

	public PostInsertHandling(
			AbstractEntityInsertAction action,
			@Nullable GeneratedValuesCollector generatedValuesCollector,
			InsertCacheHandling.CacheInsert cacheInsert) {
		this.action = action;
		this.generatedValuesCollector = generatedValuesCollector;
		this.cacheInsert = cacheInsert;
	}

	@Override
	public void handle(SessionImplementor session) {
		final var persister = action.getPersister();
		final Object entity = action.getInstance();
		final Object[] state = action.getState();


		// 1. Get EntityEntry
		final var persistenceContext = session.getPersistenceContextInternal();
		final var entry = persistenceContext.getEntry( entity );
		if ( entry == null ) {
			throw new AssertionFailure( "possible non-threadsafe access to session" );
		}

		// 2. Update EntityEntry state after insert
		entry.postInsert( state );
		if ( action instanceof DelayableEntityInsertAction delayable ) {
			delayable.completeDelayedEntityEntry( entry );
		}

		// 3. Handle generated properties (IDs, timestamps, versions, etc.) across all the tables
		final Object id = resolveIdentifier( session );
		final GeneratedValues generatedValues =
				generatedValuesCollector == null ? null : generatedValuesCollector.generatedValues();
		if ( generatedValues != null || persister.hasInsertGeneratedProperties() || persister.isVersionPropertyGenerated() ) {
			handleGeneratedProperties( id, entry, generatedValues, persistenceContext, persister, state );
		}

		// 4. Register inserted key in persistence context
		persistenceContext.registerInsertedKey( persister, id );

		// 5. Add collections by key to persistence context (if not early insert)
		if ( !action.isEarlyInsert() ) {
			action.addCollectionsByKeyToPersistenceContext( persistenceContext, state );
		}

		// 6-10. Final finalization (only for EntityInsertAction - EntityIdentityInsertAction
		// handles this inline in its execute() method)
		if ( action instanceof EntityInsertAction insertAction ) {
			// 6. Cache entity (if caching enabled)
			InsertCacheHandling.putIfNecessary( action, cacheInsert, id, insertAction.getVersion(), session );

			// 7. Handle natural ID post-save notifications
			insertAction.handleNaturalIdPostSaveNotifications( id );

			// 8. Fire POST_INSERT event listeners
			insertAction.postInsert();

			// 9. Update statistics
			final var statistics = session.getFactory().getStatistics();
			if ( statistics.isStatisticsEnabled() ) {
				statistics.insertEntity( persister.getEntityName() );
			}

			// 10. Mark action as executed
			insertAction.markExecuted();
		}
		else if ( action instanceof DelayableEntityInsertAction identityInsertAction ) {
			// Cache entity (if caching enabled)
			InsertCacheHandling.putIfNecessary( action, cacheInsert, id, identityInsertAction.getVersion(), session );

			if ( !identityInsertAction.isEarlyInsert() ) {
				// Handle natural ID post-save notifications
				identityInsertAction.handleNaturalIdPostSaveNotifications( id );
			}
			identityInsertAction.postInsert();

			final var statistics = session.getFactory().getStatistics();
			if ( statistics.isStatisticsEnabled() ) {
				statistics.insertEntity( persister.getEntityName() );
			}

			identityInsertAction.markExecuted();
		}
	}

	/// Resolves the identifier of the inserted entity.
	///
	/// An identifier generated by the insert itself is assigned to the entity here.
	/// That happens as soon as the insert of the identifier table has executed,
	/// since the operations which follow it bind the identifier.
	public Object resolveIdentifier(SessionImplementor session) {
		if ( !identifierResolved ) {
			identifier = generatedValuesCollector == null
					? action.getId()
					: resolveGeneratedIdentifier(
							generatedValuesCollector.generatedValues(),
							action.getPersister(),
							action.getInstance(),
							session
					);
			identifierResolved = true;
		}
		return identifier;
	}

	private Object resolveGeneratedIdentifier(
			GeneratedValues generatedValues,
			EntityPersister persister,
			Object entity,
			SessionImplementor session) {
		final var identifierHandle = generatedValuesCollector.getIdentifierHandle();
		if ( identifierHandle == null ) {
			return action.getId();
		}

		Object generatedId = generatedValues.getGeneratedValue( persister.getIdentifierMapping() );
		if ( generatedId == null ) {
			generatedId = persister.getIdentifier( entity, session );
		}
		if ( generatedId != null ) {
			identifierHandle.set( generatedId );
			persister.setIdentifier( entity, generatedId, session );
			if ( action instanceof DelayableEntityInsertAction identityInsertAction ) {
				identityInsertAction.setGeneratedId( generatedId );
				final var entityKey = session.generateEntityKey( generatedId, persister );
				identityInsertAction.setEntityKey( entityKey );
				session.getPersistenceContextInternal().checkUniqueness( entityKey, entity );
			}
			return generatedId;
		}
		else {
			throw new IdentifierGenerationException(
					"Null id generated for entity '" + persister.getEntityName() + "'"
			);
		}
	}

	private void handleGeneratedProperties(
			Object id,
			EntityEntry entry,
			GeneratedValues generatedValues,
			PersistenceContext persistenceContext,
			EntityPersister persister,
			Object[] state) {

		if ( persister.hasInsertGeneratedProperties() ) {
			final Object instance = action.getInstance();
			persister.processInsertGeneratedProperties(
					id,
					instance,
					state,
					generatedValues,
					action.getSession()
			);

			// If version is generated, extract it from state and update action
			if ( persister.isVersionPropertyGenerated() ) {
				final Object version = Versioning.getVersion( state, persister );
				if ( action instanceof EntityInsertAction insertAction ) {
					insertAction.setVersion( version );
				}
				else if ( action instanceof DelayableEntityInsertAction insertAction ) {
					insertAction.setVersion( version );
				}
			}
			entry.postUpdate( instance, state, getVersionFromAction() );
		}
		else if ( persister.isVersionPropertyGenerated() ) {
			// Version generated but no other generated properties
			final Object version = Versioning.getVersion( state, persister );
			if ( action instanceof EntityInsertAction insertAction ) {
				insertAction.setVersion( version );
			}
			else if ( action instanceof DelayableEntityInsertAction insertAction ) {
				insertAction.setVersion( version );
			}
			entry.postInsert( version );
		}

		// Handle row-id mapping if present
		if ( generatedValues != null && persister.getRowIdMapping() != null ) {
			final Object rowId = generatedValues.getGeneratedValue( persister.getRowIdMapping() );
			if ( rowId != null ) {
				persistenceContext.replaceEntityEntryRowId( action.getInstance(), rowId );
				if ( action instanceof DelayableEntityInsertAction identityInsertAction ) {
					identityInsertAction.setRowId( rowId );
				}
			}
		}
	}

	private Object getVersionFromAction() {
		if ( action instanceof EntityInsertAction insertAction ) {
			return insertAction.getVersion();
		}
		else if ( action instanceof DelayableEntityInsertAction insertAction ) {
			return insertAction.getVersion();
		}
		return null;
	}
}
