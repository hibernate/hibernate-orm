package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.function.Function;

import org.hibernate.audit.ModificationType;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.EntityBulkAuditSupport;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.mutation.spi.MultiTableHandlerBuildResult;
import org.hibernate.query.sqm.mutation.spi.SqmMultiTableMutationStrategy;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;

/// The mutation strategy of an audited entity hierarchy.
///
/// A bulk update or delete of an audited entity saves the identifiers of the
/// rows it modifies in an id table, and records them for the audit log of the
/// transaction, so that the audit rows are written when it completes.
///
/// @author Gavin King
public class AuditedTableMutationStrategy implements SqmMultiTableMutationStrategy {
	private final SqmMultiTableMutationStrategy delegate;
	private final PersistentTableStrategy auditIdTableStrategy;
	private final EntityBulkAuditSupport bulkAuditSupport;

	/// @param delegate a strategy based on an id table, or any other strategy, which
	///                 is replaced by a strategy based on an id table
	public AuditedTableMutationStrategy(
			SqmMultiTableMutationStrategy delegate,
			EntityMappingType rootEntityDescriptor,
			RuntimeModelCreationContext creationContext) {
		this.delegate = tableBased( delegate, rootEntityDescriptor, creationContext );
		final TemporaryTable idTable;
		if ( this.delegate instanceof LocalTemporaryTableMutationStrategy local ) {
			idTable = local.getTemporaryTable();
		}
		else if ( this.delegate instanceof GlobalTemporaryTableMutationStrategy global ) {
			idTable = global.getTemporaryTable();
		}
		else {
			idTable = ( (PersistentTableMutationStrategy) this.delegate ).getTemporaryTable();
		}
		final var dialect = creationContext.getDialect();
		final var persistentStrategy = dialect.getPersistentTemporaryTableStrategy();
		final var auditIdTable = TemporaryTable.createAuditIdTable(
				creationContext.getBootModel().getEntityBinding( rootEntityDescriptor.getEntityName() ),
				basename -> persistentStrategy.adjustTemporaryTableName( TemporaryTable.AUDIT_ID_TABLE_PREFIX + basename ),
				dialect,
				creationContext
		);
		final var sessionFactory = creationContext.getSessionFactory();
		auditIdTableStrategy = new PersistentTableStrategy( auditIdTable, sessionFactory ) {};
		bulkAuditSupport = new EntityBulkAuditSupport(
				rootEntityDescriptor.getEntityPersister(),
				idTable,
				sessionUidAccess( idTable ),
				auditIdTable,
				sessionFactory
		);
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
			// The identifiers must be saved in a table, from which the audit rows are written.
			return new PersistentTableMutationStrategy( rootEntityDescriptor, creationContext );
		}
	}

	private static Function<SharedSessionContractImplementor, String> sessionUidAccess(TemporaryTable idTable) {
		return idTable.getSessionUidColumn() == null
				? session -> {
					throw new UnsupportedOperationException( "Unexpected call to access Session uid" );
				}
				: session -> session.getSessionIdentifier().toString();
	}

	public EntityBulkAuditSupport getBulkAuditSupport() {
		return bulkAuditSupport;
	}

	/// Records the audited entities which a bulk statement modified, if any, whose
	/// identifiers the statement saved in the id table.
	static void recordBulkChange(
			EntityPersister entityDescriptor,
			ModificationType modificationType,
			int rows,
			SharedSessionContractImplementor session) {
		if ( rows > 0 && entityDescriptor.getSqmMultiTableDeleteStrategy()
				instanceof AuditedTableMutationStrategy auditedStrategy ) {
			session.getAuditWorkQueue()
					.enqueueBulkChange( auditedStrategy.bulkAuditSupport, modificationType, session );
		}
	}

	@Override
	public void prepare(MappingModelCreationProcess mappingModelCreationProcess, JdbcConnectionAccess connectionAccess) {
		delegate.prepare( mappingModelCreationProcess, connectionAccess );
		auditIdTableStrategy.prepare( mappingModelCreationProcess, connectionAccess );
	}

	@Override
	public void release(SessionFactoryImplementor sessionFactory, JdbcConnectionAccess connectionAccess) {
		delegate.release( sessionFactory, connectionAccess );
		auditIdTableStrategy.release( sessionFactory, connectionAccess );
	}

	@Override
	public MultiTableHandlerBuildResult buildHandler(
			SqmDeleteOrUpdateStatement<?> sqmStatement,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext context) {
		return delegate.buildHandler( sqmStatement, domainParameterXref, context );
	}
}
