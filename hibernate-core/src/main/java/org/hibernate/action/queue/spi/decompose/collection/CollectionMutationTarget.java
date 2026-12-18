package org.hibernate.action.queue.spi.decompose.collection;

import jakarta.annotation.Nonnull;
import org.hibernate.Incubating;
import org.hibernate.action.queue.spi.meta.CollectionTableDescriptor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.persister.collection.mutation.CollectionTableMapping;
import org.hibernate.sql.model.MutationTarget;
import org.hibernate.sql.spi.mutation.TableMapping.MutationDetails;


/// @author Steve Ebersole
/// @since 8.0
@Incubating(since = "8.0", group = "action-queue")
public interface CollectionMutationTarget extends MutationTarget<CollectionTableMapping, CollectionTableDescriptor> {
	@Override
	PluralAttributeMapping getTargetPart();

	CollectionTableMapping getCollectionTableMapping();

	CollectionTableDescriptor getCollectionTableDescriptor();

	@Override
	default CollectionTableMapping getIdentifierTableMapping() {
		return getCollectionTableMapping();
	}

	@Override
	default CollectionTableDescriptor getIdentifierTableDescriptor() {
		return getCollectionTableDescriptor();
	}

	/// Whether the collection has at least one physical index column
	boolean hasPhysicalIndexColumn();

	/// The index to bind to a statement which writes a row of the collection.
	/// Generated SQL adds the [base][org.hibernate.annotations.ListIndexBase]
	/// of a list to the index it is given, whereas custom SQL is given the
	/// stored index.
	///
	/// @param index the index of the row in the collection
	/// @param details the details of the statement the index is bound to
	@Nonnull
	Object getRowMutationIndex(@Nonnull Object index, @Nonnull MutationDetails details);

	@Override
	String getIdentifierTableName();
}
