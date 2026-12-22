package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.Map;
import java.util.function.Function;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.sql.ast.spi.CteSupport;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.spi.TemporaryTableKind;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.id.enhanced.PooledLoOptimizer;
import org.hibernate.id.enhanced.PooledLoThreadLocalOptimizer;
import org.hibernate.id.enhanced.PooledOptimizer;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.persister.state.spi.MatchingIdTable;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.persister.state.spi.StatementMutationSupport;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.mutation.internal.cte.CteInsertStrategy;
import org.hibernate.query.sqm.mutation.spi.AfterUseAction;
import org.hibernate.query.sqm.mutation.spi.BeforeUseAction;
import org.hibernate.query.sqm.mutation.spi.MultiTableHandler;
import org.hibernate.query.sqm.mutation.spi.MultiTableHandlerBuildResult;
import org.hibernate.query.sqm.mutation.spi.SqmMultiTableInsertStrategy;
import org.hibernate.query.sqm.mutation.spi.SqmMultiTableMutationStrategy;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertSelectStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/// The mutation strategy of an entity hierarchy whose state-management strategy
/// supports mutation queries with an [EntityMutationQuerySupport].
///
/// An update or delete saves the identifiers of the entities whose rows it
/// modifies in an id table, from which the support maintains its own state.
/// If the support supplies a [TableMutationLog], every statement saves them in
/// the log. Otherwise, each statement saves them in an id table of the kind
/// the dialect prefers.
///
/// @author Gavin King
public class StateManagedTableMutationStrategy implements SqmMultiTableMutationStrategy {
	private final @Nullable SqmMultiTableMutationStrategy idTableStrategy;
	private final EntityMutationQuerySupport support;

	public StateManagedTableMutationStrategy(
			EntityMutationQuerySupport support,
			EntityMappingType rootEntityDescriptor,
			RuntimeModelCreationContext creationContext) {
		this.support = support;
		this.idTableStrategy = support instanceof TableMutationLog
				? null
				: idTableStrategy( rootEntityDescriptor, creationContext );
	}

	private static TemporaryTableStrategy temporaryTableStrategy(Dialect dialect) {
		final var global = dialect.getGlobalTemporaryTableStrategy();
		if ( global != null ) {
			return global;
		}
		final var local = dialect.getLocalTemporaryTableStrategy();
		return local != null ? local : dialect.getPersistentTemporaryTableStrategy();
	}

	private SqmMultiTableMutationStrategy idTableStrategy(
			EntityMappingType rootEntityDescriptor,
			RuntimeModelCreationContext creationContext) {
		final var dialect = creationContext.getDialect();
		final var strategy = temporaryTableStrategy( dialect );
		final var root = creationContext.getBootModel().getEntityBinding( rootEntityDescriptor.getEntityName() );
		final var table = TemporaryTable.createIdTable(
				root,
				name -> strategy.adjustTemporaryTableName( TemporaryTable.ID_TABLE_PREFIX + name ),
				strategy.getTemporaryTableKind(),
				dialect,
				creationContext,
				support instanceof StatementMutationSupport direct
						? direct.getUpdateColumns( root.getRootClass() )
						: Map.of()
		);
		final var factory = creationContext.getSessionFactory();
		return switch ( strategy.getTemporaryTableKind() ) {
			case GLOBAL -> new GlobalTemporaryTableMutationStrategy( table, factory );
			case LOCAL -> new LocalTemporaryTableMutationStrategy( table, factory );
			case PERSISTENT -> new PersistentTableMutationStrategy( table, factory );
		};
	}

	/// Stage rows until the log has seen the generated identifiers. For a pooled
	/// sequence we may instead generate the identifiers in a CTE and append the
	/// keys returned by the base insert to the log in the same statement.
	public static SqmMultiTableInsertStrategy insertStrategy(
			EntityMappingType entityDescriptor,
			RuntimeModelCreationContext creationContext,
			boolean needsIdGeneration
	) {
		final var dialect = creationContext.getDialect();
		final var strategy = temporaryTableStrategy( dialect );
		final var table = TemporaryTable.createEntityTable(
				creationContext.getMetadata().getEntityBinding( entityDescriptor.getEntityName() ),
				name -> strategy.adjustTemporaryTableName( TemporaryTable.ENTITY_TABLE_PREFIX + name ),
				strategy.getTemporaryTableKind(),
				dialect,
				creationContext,
				!needsIdGeneration
		);
		final var factory = creationContext.getSessionFactory();
		final SqmMultiTableInsertStrategy tables = switch ( strategy.getTemporaryTableKind() ) {
			case GLOBAL -> new GlobalTemporaryTableInsertStrategy( table, factory );
			case LOCAL -> new LocalTemporaryTableInsertStrategy( table, factory );
			case PERSISTENT -> new PersistentTableInsertStrategy( table, factory );
		};
		final var target = entityDescriptor.getEntityPersister();
		if ( needsIdGeneration && target.getMutationQuerySupport() instanceof MutationLog
				&& !target.hasMultipleTables() && target.getSoftDeleteMapping() == null
				&& dialect.getCteSupport().supports( CteSupport.MutationFeature.RETURNING_INTO_INSERT )
				&& target.getGenerator() instanceof SequenceStyleGenerator generator
				&& generator.supportsBulkInsertionIdentifierGeneration()
				&& ( generator.getOptimizer() instanceof PooledOptimizer
					|| generator.getOptimizer() instanceof PooledLoOptimizer
					|| generator.getOptimizer() instanceof PooledLoThreadLocalOptimizer ) ) {
			return new PooledInsertStrategy( tables, new CteInsertStrategy( target, creationContext ) );
		}
		return tables;
	}

	private record PooledInsertStrategy(
			SqmMultiTableInsertStrategy tables,
			CteInsertStrategy cte
	) implements SqmMultiTableInsertStrategy {
		@Override
		public void prepare(MappingModelCreationProcess creationProcess, JdbcConnectionAccess connectionAccess) {
			tables.prepare( creationProcess, connectionAccess );
		}

		@Override
		public void release(SessionFactoryImplementor factory, JdbcConnectionAccess connectionAccess) {
			tables.release( factory, connectionAccess );
		}

		@Override
		public MultiTableHandlerBuildResult buildHandler(
				SqmInsertStatement<?> statement,
				DomainParameterXref xref,
				DomainQueryExecutionContext context
		) {
			// The CTE generator numbers the source rows starting at one. A
			// set operation would restart numbering in each query part.
			final boolean useCte = statement instanceof SqmInsertSelectStatement<?> insert
					&& insert.getCteStatements().isEmpty()
					&& insert.getSelectQueryPart() instanceof SqmQuerySpec<?> query
					&& !query.isDistinct() && query.getOffsetExpression() == null
					&& query.getFetchExpression() == null;
			return ( useCte ? cte : tables ).buildHandler( statement, xref, context );
		}
	}

	/// The id table of a statement, as seen by the support.
	static MatchingIdTable matchingIdTable(
			TemporaryTable idTable,
			Function<SharedSessionContractImplementor, String> sessionUidAccess) {
		return new TemporaryTableMatchingIds( idTable, idTable.getPrimaryKeyColumns(), sessionUidAccess );
	}

	@Override
	public void prepare(MappingModelCreationProcess mappingModelCreationProcess, JdbcConnectionAccess connectionAccess) {
		if ( idTableStrategy != null ) {
			idTableStrategy.prepare( mappingModelCreationProcess, connectionAccess );
		}
		support.prepare( mappingModelCreationProcess, connectionAccess );
	}

	@Override
	public void release(SessionFactoryImplementor sessionFactory, JdbcConnectionAccess connectionAccess) {
		if ( idTableStrategy != null ) {
			idTableStrategy.release( sessionFactory, connectionAccess );
		}
		support.release( sessionFactory, connectionAccess );
	}

	@Override
	public MultiTableHandlerBuildResult buildHandler(
			SqmDeleteOrUpdateStatement<?> sqmStatement,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext context) {
		if ( !( support instanceof TableMutationLog log ) ) {
			return castNonNull( idTableStrategy ).buildHandler( sqmStatement, domainParameterXref, context );
		}
		else {
			final var firstJdbcParameterBindings = new MutableObject<JdbcParameterBindings>();
			final var logStrategy = new LogTableStrategy( log.getTableStrategy() );
			final Function<SharedSessionContractImplementor, String> statementUid = log::getStatementUid;
			final MultiTableHandler handler =
					sqmStatement instanceof SqmDeleteStatement<?> sqmDelete
							? new TableBasedDeleteHandler(
									sqmDelete,
									domainParameterXref,
									log.getTable(),
									logStrategy,
									false,
									statementUid,
									context,
									firstJdbcParameterBindings
							)
							: new TableBasedUpdateHandler(
									(SqmUpdateStatement<?>) sqmStatement,
									domainParameterXref,
									log.getTable(),
									logStrategy,
									false,
									statementUid,
									context,
									firstJdbcParameterBindings
							);
			return new MultiTableHandlerBuildResult( handler, firstJdbcParameterBindings.get() );
		}
	}

	/// The strategy of a log, whose rows are kept after each statement, and which
	/// the support creates and drops.
	private record LogTableStrategy(TemporaryTableStrategy strategy) implements TemporaryTableStrategy {
		@Override
		public String adjustTemporaryTableName(String desiredTableName) {
			return strategy.adjustTemporaryTableName( desiredTableName );
		}

		@Override
		public TemporaryTableKind getTemporaryTableKind() {
			return strategy.getTemporaryTableKind();
		}

		@Override
		public @Nullable String getTemporaryTableCreateOptions() {
			return strategy.getTemporaryTableCreateOptions();
		}

		@Override
		public String getTemporaryTableCreateCommand() {
			return strategy.getTemporaryTableCreateCommand();
		}

		@Override
		public String getTemporaryTableDropCommand() {
			return strategy.getTemporaryTableDropCommand();
		}

		@Override
		public String getTemporaryTableTruncateCommand() {
			return strategy.getTemporaryTableTruncateCommand();
		}

		@Override
		public String getCreateTemporaryTableColumnAnnotation(int sqlTypeCode) {
			return strategy.getCreateTemporaryTableColumnAnnotation( sqlTypeCode );
		}

		@Override
		public AfterUseAction getTemporaryTableAfterUseAction() {
			return AfterUseAction.NONE;
		}

		@Override
		public BeforeUseAction getTemporaryTableBeforeUseAction() {
			return BeforeUseAction.NONE;
		}

		@Override
		public boolean supportsTemporaryTablePrimaryKey() {
			return strategy.supportsTemporaryTablePrimaryKey();
		}

		@Override
		public boolean supportsTemporaryTableNullConstraint() {
			return strategy.supportsTemporaryTableNullConstraint();
		}
	}
}
