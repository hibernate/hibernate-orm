package org.hibernate.action.queue.internal.decompose.collection;

import jakarta.annotation.Nonnull;

import org.hibernate.action.queue.spi.decompose.collection.CollectionJdbcOperations;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.action.queue.spi.meta.TableDescriptor;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.util.collections.IdentityMap;
import org.hibernate.metamodel.mapping.internal.EntityCollectionPart;
import org.hibernate.persister.collection.OneToManyPersister;
import org.hibernate.persister.entity.EntityPersister;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/// One-to-many decomposer for table-per-subclass inheritance where each concrete subclass
/// has its own table, requiring different JDBC operations per subclass.
/// @author Steve Ebersole
public class TablePerSubclassOneToManyDecomposer extends AbstractOneToManyDecomposer {
	private final IdentityMap<EntityPersister,CollectionJdbcOperations> operationsBySubclass;
	/// The operations for each table which holds rows of the element type.
	/// An abstract class with subclasses has no table of its own.
	private final List<CollectionJdbcOperations> operationsByTable = new ArrayList<>();

	public TablePerSubclassOneToManyDecomposer(
			OneToManyPersister persister,
			SessionFactoryImplementor factory,
			CollectionMutationPlanContributor mutationPlanContributor) {
		super( persister, factory, mutationPlanContributor );

		var elementDescriptor = (EntityCollectionPart) persister.getAttributeMapping().getElementDescriptor();
		var associatedType = elementDescriptor.getAssociatedEntityMappingType();

		int count = associatedType.getSubMappingTypes().size() + 1;
		operationsBySubclass = IdentityMap.instantiateSequenced( count );

		final var associatedEntityPersister = associatedType.getEntityPersister();
		operationsBySubclass.put( associatedEntityPersister, buildJdbcOperations( associatedEntityPersister ) );

		associatedType.getSubMappingTypes().forEach( subclassMapping -> {
			final var subclassPersister = subclassMapping.getEntityPersister();
			operationsBySubclass.put( subclassPersister, buildJdbcOperations( subclassPersister ) );
		} );

		for ( var elementPersister : persister.getElementPersistersWithTable() ) {
			operationsByTable.add( operationsBySubclass.get( elementPersister ) );
		}
	}

	private CollectionJdbcOperations buildJdbcOperations(
			EntityPersister entityPersister) {
		return buildJdbcOperations( concreteTableDescriptor( entityPersister ) );
	}

	private TableDescriptor concreteTableDescriptor(EntityPersister subclassPersister) {
		final var tableDescriptor = subclassPersister.getIdentifierTableDescriptor();
		final var tableName = subclassPersister.getMappedTableDetails().getTableName();
		if ( tableDescriptor.name().equals( tableName ) ) {
			return tableDescriptor;
		}
		return new TableDescriptor() {
			@Override
			public String name() {
				return tableName;
			}

			@Override
			public boolean isOptional() {
				return tableDescriptor.isOptional();
			}

			@Override
			public org.hibernate.action.queue.spi.meta.TableKeyDescriptor keyDescriptor() {
				return tableDescriptor.keyDescriptor();
			}

			@Override
			public boolean isSelfReferential() {
				return tableDescriptor.isSelfReferential();
			}

			@Override
			public boolean hasUniqueConstraints() {
				return tableDescriptor.hasUniqueConstraints();
			}

			@Override
			public boolean cascadeDeleteEnabled() {
				return tableDescriptor.cascadeDeleteEnabled();
			}

			@Override
			public org.hibernate.sql.spi.mutation.TableMapping.MutationDetails insertDetails() {
				return tableDescriptor.insertDetails();
			}

			@Override
			public org.hibernate.sql.spi.mutation.TableMapping.MutationDetails updateDetails() {
				return tableDescriptor.updateDetails();
			}

			@Override
			public org.hibernate.sql.spi.mutation.TableMapping.MutationDetails deleteDetails() {
				return tableDescriptor.deleteDetails();
			}

			@Override
			public int getRelativePosition() {
				return tableDescriptor.getRelativePosition();
			}
		};
	}

	@Override
	protected CollectionJdbcOperations selectJdbcOperations(Object entry, SharedSessionContractImplementor session) {
		final var element = entry instanceof Map.Entry<?,?> mapEntry ? mapEntry.getValue() : entry;
		return operationsBySubclass.get( persister.getConcreteElementPersister( element, session ) );
	}

	@Override
	protected void planRemoveAll(
			@Nonnull Object key,
			int ordinalBase,
			@Nonnull Consumer<FlushOperation> operationConsumer
	) {
		for ( var jdbcOperations : operationsByTable ) {
			planRemoveAll( jdbcOperations, key, ordinalBase, operationConsumer );
		}
	}
}
