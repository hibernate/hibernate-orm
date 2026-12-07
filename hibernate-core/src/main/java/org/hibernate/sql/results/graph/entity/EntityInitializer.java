package org.hibernate.sql.results.graph.entity;

import org.hibernate.engine.spi.EntityKey;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import jakarta.annotation.Nullable;

/**
 * Initializer implementation for initializing entity references.
 *
 * @author Steve Ebersole
 */
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT })
public interface EntityInitializer<Data extends InitializerData> extends InitializerParent<Data> {

	/**
	 * Get the descriptor for the type of entity being initialized
	 */
	EntityPersister getEntityDescriptor();

	EntityPersister getConcreteDescriptor(Data data);

	default EntityPersister getConcreteDescriptor(RowProcessingState rowProcessingState) {
		return getConcreteDescriptor( getData( rowProcessingState ) );
	}

	/**
	 * Get the target entity instance for the currently processing "row".
	 *
	 * @apiNote Calling this method is only valid from the time
	 * {@link #resolveKey(InitializerData)} has been called until {@link #finishUpRow(InitializerData)}
	 * has been called for the currently processing row
	 */
	default Object getTargetInstance(Data data) {
		return getResolvedInstance( data );
	}
	default Object getTargetInstance(RowProcessingState rowProcessingState) {
		return getTargetInstance( getData( rowProcessingState ) );
	}

	default @Nullable EntityKey resolveEntityKeyOnly(RowProcessingState rowProcessingState) {
		final Data data = getData( rowProcessingState );
		resolveKey( data );
		final EntityKey entityKey = rowProcessingState.getSession().generateEntityKey(
				getEntityIdentifier( data ),
				getConcreteDescriptor( data )
		);
		finishUpRow( data );
		return entityKey;
	}

	/** The key of the entity after the current row has been initialized. */
	default @Nullable EntityKey getEntityKey(RowProcessingState rowProcessingState) {
		final var data = getData( rowProcessingState );
		final var identifier = getEntityIdentifier( data );
		return identifier == null ? null : rowProcessingState.getSession().generateEntityKey(
				identifier,
				getConcreteDescriptor( data )
		);
	}

	/** The stored key when a restriction excluded this association's target. */
	default @Nullable Object getFilteredAssociationKey(RowProcessingState rowProcessingState) {
		return null;
	}

	@Nullable Object getEntityIdentifier(Data data);
	default @Nullable Object getEntityIdentifier(RowProcessingState rowProcessingState) {
		return getEntityIdentifier( getData( rowProcessingState ) );
	}

	/**
	 * Resets the resolved entity registrations by i.e. removing {@link org.hibernate.engine.spi.EntityHolder}.
	 *
	 * @see org.hibernate.sql.results.graph.embeddable.EmbeddableInitializer#resetResolvedEntityRegistrations(RowProcessingState)
	 */
	default void resetResolvedEntityRegistrations(RowProcessingState rowProcessingState) {
	}

	@Override
	default boolean isEntityInitializer() {
		return true;
	}

	@Override
	default EntityInitializer<?> asEntityInitializer() {
		return this;
	}

}
