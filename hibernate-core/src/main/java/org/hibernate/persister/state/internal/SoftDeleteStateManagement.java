package org.hibernate.persister.state.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.action.queue.internal.decompose.collection.SoftDeleteCollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.RootClass;
import org.hibernate.action.queue.spi.decompose.entity.EntityMutationPlanContributor;
import org.hibernate.action.queue.internal.decompose.entity.SoftDeleteEntityMutationPlanContributor;
import org.hibernate.metamodel.mapping.AuxiliaryMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.DeleteCoordinator;
import org.hibernate.persister.entity.mutation.DeleteCoordinatorSoft;
import org.hibernate.persister.state.spi.StateManagementGraphIntegration;

import static org.hibernate.boot.model.internal.SoftDeleteHelper.resolveSoftDeleteMapping;

/**
 * @author Gavin King
 *
 * @since 7.4
 */
public final class SoftDeleteStateManagement extends AbstractStateManagement {
	public static final SoftDeleteStateManagement INSTANCE = new SoftDeleteStateManagement();

	private final StateManagementGraphIntegration graphIntegration = new StateManagementGraphIntegration() {
		@Nonnull
		@Override
		public EntityMutationPlanContributor createEntityMutationPlanContributor(@Nonnull EntityPersister persister) {
			return new SoftDeleteEntityMutationPlanContributor( persister, persister.getFactory() );
		}

		@Nonnull
		@Override
		public CollectionMutationPlanContributor createCollectionMutationPlanContributor(
				@Nonnull CollectionPersister persister) {
			if ( persister.isOneToMany() ) {
				return CollectionMutationPlanContributor.STANDARD;
			}
			final var mapping = persister.getAttributeMapping().getSoftDeleteMapping();
			return mapping == null ? CollectionMutationPlanContributor.STANDARD
					: new SoftDeleteCollectionMutationPlanContributor( mapping );
		}
	};

	private SoftDeleteStateManagement() {
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Graph ActionQueue integration

	@Nonnull
	@Override
	public StateManagementGraphIntegration getGraphIntegration() {
		return graphIntegration;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Legacy ActionQueue integration

	@Nonnull
	@Override
	public DeleteCoordinator createDeleteCoordinator(@Nonnull EntityPersister persister) {
		return new DeleteCoordinatorSoft( persister, persister.getFactory() );
	}

	@Nullable
	@Override
	public AuxiliaryMapping createAuxiliaryMapping(
			@Nonnull EntityPersister persister,
			@Nonnull RootClass rootClass,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		return resolveSoftDeleteMapping( persister, rootClass, persister.getIdentifierTableName(), creationProcess );
	}

	@Nullable
	@Override
	public AuxiliaryMapping createAuxiliaryMapping(
			@Nonnull PluralAttributeMapping pluralAttributeMapping,
			@Nonnull Collection bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		return resolveSoftDeleteMapping( pluralAttributeMapping, bootDescriptor,
				pluralAttributeMapping.getSeparateCollectionTable(), creationProcess );
	}
}
