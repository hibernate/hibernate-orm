package org.hibernate.temporal.bitemporal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.RootClass;
import org.hibernate.metamodel.mapping.AuxiliaryMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.internal.TemporalStateManagement;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.persister.state.spi.RowRestrictionCollector;
import org.hibernate.persister.state.spi.StateManagement;
import org.hibernate.persister.state.spi.StateManagementGraphIntegration;
import org.hibernate.persister.state.spi.StateManagementLegacyIntegration;

/// State management for [bitemporal][Bitemporal] entities.
///
/// The system effectivity is managed by the single table temporal state
/// management, to which this implementation delegates. The business
/// effectivity is added by [BitemporalMapping], which restricts reads to
/// rows effective at the [BusinessTime] of the session. Writes are those
/// of a temporal entity, except that the business version belongs to the
/// key of a row, which restricts the update ending a row in system time to
/// the business period of the instance.
public final class BitemporalStateManagement implements StateManagement {
	public static final BitemporalStateManagement INSTANCE = new BitemporalStateManagement();

	private BitemporalStateManagement() {
	}

	@Override
	@Nonnull
	public TemporalMapping createAuxiliaryMapping(
			@Nonnull EntityPersister persister,
			@Nonnull RootClass bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationContext) {
		final var businessFields = BusinessFields.of( bootDescriptor.getMappedClass() );
		// NOTE: internal dependency, the system effectivity is the temporal mapping
		final var systemEffectivity =
				TemporalStateManagement.INSTANCE.createAuxiliaryMapping( persister, bootDescriptor, creationContext );
		return new BitemporalMapping(
				systemEffectivity,
				persister,
				businessFields.effective(),
				businessFields.superseded(),
				creationContext
		);
	}

	@Nullable
	@Override
	public AuxiliaryMapping createAuxiliaryMapping(
			@Nonnull PluralAttributeMapping pluralAttributeMapping,
			@Nonnull Collection bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationContext) {
		// collections are not supported
		return null;
	}

	@Override
	public void contributeRowRestrictions(
			@Nonnull EntityPersister persister,
			@Nonnull RowRestrictionCollector restrictions) {
		// NOTE: internal dependency, the current row in system time is that of a temporal entity
		TemporalStateManagement.INSTANCE.contributeRowRestrictions( persister, restrictions );
		// an instance has a current row for each business period
		final var businessFields = BusinessFields.of( persister.getMappedClass() );
		restrictions.addKeyRestriction( persister.findAttributeMapping( businessFields.version() ) );
	}

	@Override @Nonnull
	public StateManagementGraphIntegration getGraphIntegration() {
		// NOTE: internal dependency, writes are those of a temporal entity
		return TemporalStateManagement.INSTANCE.getGraphIntegration();
	}

	@Override @Nonnull
	public StateManagementLegacyIntegration getLegacyIntegration() {
		// The legacy action queue is not supported, but its coordinators
		// are created eagerly by the persister, even when the graph
		// action queue is used.
		return TemporalStateManagement.INSTANCE.getLegacyIntegration();
	}
}
