package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.function.Function;

import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.persister.state.spi.MatchingIdTable;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.mutation.spi.MultiTableHandlerBuildResult;
import org.hibernate.query.sqm.mutation.spi.SqmMultiTableMutationStrategy;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;

/// The mutation strategy of an entity hierarchy whose state-management strategy
/// supports mutation queries with an [EntityMutationQuerySupport].
///
/// An update or delete saves the identifiers of the entities whose rows it
/// modifies in an id table, from which the support maintains its own state.
///
/// @author Gavin King
public class StateManagedTableMutationStrategy implements SqmMultiTableMutationStrategy {
	private final SqmMultiTableMutationStrategy delegate;
	private final EntityMutationQuerySupport support;

	/// @param delegate a strategy based on an id table, or any other strategy, which
	///                 is replaced by a strategy based on an id table
	public StateManagedTableMutationStrategy(
			SqmMultiTableMutationStrategy delegate,
			EntityMutationQuerySupport support,
			EntityMappingType rootEntityDescriptor,
			RuntimeModelCreationContext creationContext) {
		this.delegate = tableBased( delegate, rootEntityDescriptor, creationContext );
		this.support = support;
	}

	private static SqmMultiTableMutationStrategy tableBased(
			SqmMultiTableMutationStrategy strategy,
			EntityMappingType rootEntityDescriptor,
			RuntimeModelCreationContext creationContext) {
		if ( strategy instanceof LocalTemporaryTableMutationStrategy
				|| strategy instanceof GlobalTemporaryTableMutationStrategy
				|| strategy instanceof PersistentTableMutationStrategy ) {
			return strategy;
		}
		else {
			// The support reads the identifiers from a table.
			return new PersistentTableMutationStrategy( rootEntityDescriptor, creationContext );
		}
	}

	/// The id table of a statement, as seen by the support.
	static MatchingIdTable matchingIdTable(
			TemporaryTable idTable,
			Function<SharedSessionContractImplementor, String> sessionUidAccess) {
		return new TemporaryTableMatchingIds( idTable, sessionUidAccess );
	}

	@Override
	public void prepare(MappingModelCreationProcess mappingModelCreationProcess, JdbcConnectionAccess connectionAccess) {
		delegate.prepare( mappingModelCreationProcess, connectionAccess );
		support.prepare( mappingModelCreationProcess, connectionAccess );
	}

	@Override
	public void release(SessionFactoryImplementor sessionFactory, JdbcConnectionAccess connectionAccess) {
		delegate.release( sessionFactory, connectionAccess );
		support.release( sessionFactory, connectionAccess );
	}

	@Override
	public MultiTableHandlerBuildResult buildHandler(
			SqmDeleteOrUpdateStatement<?> sqmStatement,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext context) {
		return delegate.buildHandler( sqmStatement, domainParameterXref, context );
	}
}
