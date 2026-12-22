package org.hibernate.query.sqm.internal;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.batch.UnbatchableStatementException;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.BasicEntityIdentifierMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.NonSelectQueryPlan;
import org.hibernate.query.sqm.mutation.internal.GeneratedIdentifierInsert;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertValuesStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import static org.hibernate.dialect.generated.spi.GeneratedValuesSupport.Capability.BULK_INSERT_RETURNING;
import static org.hibernate.dialect.sql.ast.spi.CteSupport.MutationFeature.RETURNING_INTO_CTE;

/// Logs the keys generated for a single-table insert when SQL cannot write
/// them directly to the log. Only the set of identifiers matters. In particular
/// the database is free to return the keys in any order.
public final class GeneratedIdentifierInsertQueryPlan extends SimpleNonSelectQueryPlan {
	private enum Retrieval { RETURNING, GENERATED_KEYS, INDIVIDUAL_ROWS }

	private final EntityPersister target;
	private final MutationLog log;
	private final Retrieval retrieval;

	private GeneratedIdentifierInsertQueryPlan(
			EntityPersister target,
			SqmInsertStatement<?> statement,
			DomainParameterXref xref,
			MutationLog log,
			Retrieval retrieval
	) {
		super( statement, xref );
		this.target = target;
		this.log = log;
		this.retrieval = retrieval;
	}

	public static @Nullable NonSelectQueryPlan tryBuild(
			EntityPersister target,
			SqmInsertStatement<?> statement,
			DomainParameterXref xref,
			MutationLog log
	) {
		if ( !( target.getIdentifierMapping() instanceof BasicEntityIdentifierMapping )
				|| !statement.getCteStatements().isEmpty() || target.getSoftDeleteMapping() != null ) {
			return null;
		}
		final var dialect = target.getFactory().getJdbcServices().getDialect();
		// A second data-modifying CTE can log the keys in the same statement
		// even when the returning rows cannot feed an enclosing INSERT.
		if ( dialect.getCteSupport().supports( RETURNING_INTO_CTE ) ) {
			return null;
		}
		final var delegate = target.getInsertDelegate();
		final Retrieval retrieval;
		if ( dialect.getGeneratedValuesSupport().supports( BULK_INSERT_RETURNING ) ) {
			retrieval = Retrieval.RETURNING;
		}
		else if ( delegate == null ) {
			return null;
		}
		else if ( delegate.supportsBulkInsertGeneratedKeys() ) {
			retrieval = Retrieval.GENERATED_KEYS;
		}
		else if ( statement instanceof SqmInsertValuesStatement<?> values && canInsertIndividually( values ) ) {
			retrieval = Retrieval.INDIVIDUAL_ROWS;
		}
		else {
			// Stage the source before any writes, in particular for a self-insert.
			return null;
		}
		return new GeneratedIdentifierInsertQueryPlan( target, statement, xref, log, retrieval );
	}

	/// When splitting a VALUES list, later tuples must not observe earlier inserts.
	private static boolean canInsertIndividually(SqmInsertValuesStatement<?> insert) {
		final var rows = insert.getValuesList();
		return rows.size() == 1 || rows.stream().allMatch(
				row -> row.getExpressions().stream().allMatch(
						expression -> expression instanceof SqmLiteral<?> || expression instanceof SqmParameter<?>
				)
		);
	}

	@Override
	protected MutationStatement prepareMutationStatement(MutationStatement mutation) {
		if ( retrieval == Retrieval.RETURNING ) {
			final var key = target.getIdentifierTableMapping().getKeyMapping().getKeyColumn( 0 );
			final var column = new ColumnReference( mutation.getTargetTable(), key.getColumnName(), key.getJdbcMapping() );
			( (InsertSelectStatement) mutation ).applyReturningColumns( List.of( column ) );
		}
		return mutation;
	}

	@Override
	public BatchInterpretation interpretForBatch(
			DomainQueryExecutionContext context,
			boolean lookupAssociationKeys
	) {
		throw new UnbatchableStatementException(
				"Mutation logging requires an individual statement identifier for each execution",
				getStatement().toHqlString()
		);
	}

	@Override
	protected int execute(
			CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> interpretation,
			JdbcParameterBindings bindings,
			ExecutionContext context
	) {
		final var operation = interpretation.jdbcOperation();
		final var session = context.getSession();
		if ( retrieval == Retrieval.INDIVIDUAL_ROWS ) {
			session.autoFlushIfRequired( operation.getAffectedTableNames() );
			final var insert = (InsertSelectStatement) interpretation.statement();
			final var rows = insert.getValuesList();
			log.beginStatement( session );
			if ( rows.size() == 1 ) {
				final var id = new GeneratedIdentifierInsert( target, operation ).execute( bindings, context );
				log.appendGeneratedIdentifiers( 1, () -> id, context );
			}
			else {
				final var iterator = rows.iterator();
				log.appendGeneratedIdentifiers(
						rows.size(),
						() -> GeneratedIdentifierInsert.forRow( target, insert, iterator.next(), bindings, context )
								.execute( bindings, context ),
						context
				);
			}
			return rows.size();
		}
		final var mapping = (BasicEntityIdentifierMapping) target.getIdentifierMapping();
		final var ids = session.getJdbcServices().getJdbcMutationExecutor().executeReturning(
				operation,
				bindings,
				mapping.getJdbcMapping(),
				retrieval == Retrieval.GENERATED_KEYS,
				context
		);
		if ( !ids.isEmpty() ) {
			log.beginStatement( session );
			log.appendGeneratedIdentifiers( ids.size(), ids.iterator()::next, context );
		}
		return ids.size();
	}

	@Override
	public void afterExecution(SharedSessionContractImplementor session) {
		log.recordChange( MutationLog.Change.CREATE, session );
	}
}
