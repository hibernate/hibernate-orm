package org.hibernate.loader.ast.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.LockOptions;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.SubselectFetch;
import org.hibernate.metamodel.mapping.EntityMappingType;

class BatchIdExecutionContext extends SingleIdExecutionContext {

	public BatchIdExecutionContext(
			@Nonnull Object entityId,
			@Nullable Object entityInstance,
			@Nonnull EntityMappingType rootEntityDescriptor,
			@Nullable Boolean readOnly,
			@Nonnull LockOptions lockOptions,
			@Nonnull SubselectFetch.RegistrationHandler subSelectFetchableKeysHandler,
			@Nonnull SharedSessionContractImplementor session) {
		super( entityId, entityInstance, rootEntityDescriptor, readOnly, lockOptions, subSelectFetchableKeysHandler, session );
	}

	@Override
	public boolean isEntityBatchLoad() {
		return true;
	}
}
