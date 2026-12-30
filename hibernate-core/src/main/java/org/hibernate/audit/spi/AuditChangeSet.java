package org.hibernate.audit.spi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;

/// Transaction-scoped audit change set with shared audit merge semantics.
///
/// This type deliberately knows nothing about how audit work is executed. It
/// only records entity and collection audit changes and merges repeated entity
/// changes for the same [EntityKey]. Legacy audit infrastructure may
/// consume the resulting changes by invoking legacy writers directly, while the
/// graph action queue may consume the same merged changes by materializing graph
/// flush operations.
///
/// Entity changes are merged because there can only be one audit row for a given
/// entity key in a transaction. An entity change carries no entity state, since
/// an audit row is copied from a row which the database holds: the current row
/// of the entity, or its previous audit row. Collection changes are grouped
/// by role and retain only the keys touched during the transaction.
///
/// @param <E> the execution-specific entity audit handler carried with entity changes
/// @param <C> the execution-specific collection audit handler carried with collection changes
///
/// @author Marco Belladelli
/// @author Steve Ebersole
///
/// @since 8.0
public class AuditChangeSet<E, C> {
	private final Map<EntityKey, MutableEntityChange<E>> entityChanges = new LinkedHashMap<>();
	private final Map<CollectionPersister, CollectionChange<C>> collectionChanges = new LinkedHashMap<>();

	/// Add or merge an entity audit change.
	///
	/// If this is the first change for `entityKey`, it is stored as-is.
	/// Otherwise, the existing and incoming modification types are collapsed using
	/// audit semantics: for example ADD followed by MOD remains ADD, MOD followed
	/// by DEL becomes DEL, and ADD followed by DEL removes the audit change.
	public void addEntityChange(
			EntityKey entityKey,
			ModificationType modificationType,
			E entityAuditHandler) {
		entityChanges.compute( entityKey, (key, existing) -> existing == null
				? new MutableEntityChange<>( modificationType, entityAuditHandler )
				: merge( existing, modificationType ) );
	}

	/// An index write needs an entity revision only if the entity has no revision of its own.
	public void addIndexedElementChange(EntityEntry entry, Function<EntityPersister, E> handler) {
		entityChanges.computeIfAbsent( entry.getEntityKey(),
				key -> new MutableEntityChange<>( ModificationType.MOD, handler.apply( entry.getPersister() ) ) );
	}

	/// Keep the owner key only to decide whether a collection change is
	/// the sole reason to record a revision of its owner.
	public void addCollectionChange(
			@Nonnull CollectionPersister persister,
			@Nonnull CollectionKey key,
			@Nullable EntityKey owner,
			@Nonnull C writer
	) {
		collectionChanges.computeIfAbsent( persister, role -> new CollectionChange<>( role, new LinkedHashMap<>(), writer ) )
				.owners().putIfAbsent( key, owner );
	}

	/// An existing ADD, MOD or DEL already accounts for the owner. Its
	/// collection rows may be batched with the other unconditional copies.
	void resolveOwners(@Nonnull CollectionChange<C> change) {
		change.owners().replaceAll( (key, owner) -> entityChanges.containsKey( owner ) ? null : owner );
	}

	boolean hasEntityChanges() {
		return !entityChanges.isEmpty();
	}

	/// Return the merged entity audit changes in encounter order.
	public List<EntityChange<E>> entityChanges() {
		final List<EntityChange<E>> changes = new ArrayList<>( entityChanges.size() );
		for ( var entry : entityChanges.entrySet() ) {
			final MutableEntityChange<E> change = entry.getValue();
			changes.add( new EntityChange<>(
					entry.getKey(),
					change.modificationType,
					change.entityAuditHandler
			) );
		}
		return changes;
	}

	/// Return the recorded collection audit changes in encounter order.
	public List<CollectionChange<C>> collectionChanges() {
		return List.copyOf( collectionChanges.values() );
	}

	/// Remove and return the entity audit changes whose keys satisfy the given condition.
	public List<EntityChange<E>> removeEntityChanges(Predicate<EntityKey> condition) {
		final List<EntityChange<E>> removed = new ArrayList<>();
		final var iterator = entityChanges.entrySet().iterator();
		while ( iterator.hasNext() ) {
			final var entry = iterator.next();
			if ( condition.test( entry.getKey() ) ) {
				final MutableEntityChange<E> change = entry.getValue();
				removed.add( new EntityChange<>( entry.getKey(), change.modificationType, change.entityAuditHandler ) );
				iterator.remove();
			}
		}
		return removed;
	}

	public boolean isEmpty() {
		return entityChanges.isEmpty() && collectionChanges.isEmpty();
	}

	public void clear() {
		entityChanges.clear();
		collectionChanges.clear();
	}

	private static <E> MutableEntityChange<E> merge(MutableEntityChange<E> existing, ModificationType incoming) {
		final ModificationType merged = mergeModificationType( existing.modificationType, incoming );
		if ( merged == null ) {
			return null;
		}
		else {
			existing.modificationType = merged;
			return existing;
		}
	}

	private static ModificationType mergeModificationType(
			ModificationType existing,
			ModificationType incoming) {
		return switch ( existing ) {
			case ADD -> switch ( incoming ) {
				case ADD, MOD -> ModificationType.ADD;
				case DEL -> null;
			};
			case MOD -> switch ( incoming ) {
				case ADD -> ModificationType.ADD;
				case MOD -> ModificationType.MOD;
				case DEL -> ModificationType.DEL;
			};
			case DEL -> switch ( incoming ) {
				case ADD -> ModificationType.MOD;
				case MOD, DEL -> ModificationType.DEL;
			};
		};
	}

	/// A merged entity audit change.
	///
	/// @param entityKey the persistence-context key of the audited entity
	/// @param modificationType the merged audit modification type
	/// @param entityAuditHandler the execution-specific handler used to consume this change
	/// @param <E> the entity audit handler type
	public record EntityChange<E>(
			EntityKey entityKey,
			ModificationType modificationType,
			E entityAuditHandler) {
	}

	/// The collections of one role. A null owner means that the collection
	/// copy does not need to report an individual row count.
	public record CollectionChange<C>(
			@Nonnull CollectionPersister persister,
			@Nonnull Map<CollectionKey, EntityKey> owners,
			@Nonnull C collectionAuditHandler
	) {
	}

	private static class MutableEntityChange<E> {
		ModificationType modificationType;
		final E entityAuditHandler;

		private MutableEntityChange(ModificationType modificationType, E entityAuditHandler) {
			this.modificationType = modificationType;
			this.entityAuditHandler = entityAuditHandler;
		}
	}
}
