package org.hibernate.query.sqm.internal;

import java.util.ArrayList;

import jakarta.annotation.Nullable;

import org.hibernate.batch.UnbatchableStatementException;
import org.hibernate.dialect.sql.ast.spi.ChangeTableKind;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.dialect.sql.ast.spi.MutationSyntaxCapability;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.NonSelectQueryPlan;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.query.sqm.tree.spi.SqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.AbstractMutationStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.cte.CteColumn;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.ChangeTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import static org.hibernate.dialect.sql.ast.spi.CteSupport.MutationFeature.RETURNING_INTO_INSERT;

/// Captures affected identifiers in the same statement that modifies the rows.
/// The outer insert into the transaction log adds one row per entity and so its
/// JDBC update count is the result of the mutation. The original predicate is
/// evaluated by the mutation itself, including under concurrent updates.
public final class ReturningMutationQueryPlan extends SimpleNonSelectQueryPlan {
	private final EntityPersister target;
	private final MutationLog log;
	private final MutationLog.Change change;
	private final @Nullable ChangeTableKind changeTable;

	private ReturningMutationQueryPlan(
			EntityPersister target,
			SqmDmlStatement<?> statement,
			DomainParameterXref xref,
			MutationLog log,
			MutationLog.Change change,
			@Nullable ChangeTableKind changeTable
	) {
		super( statement, xref );
		this.target = target;
		this.log = log;
		this.change = change;
		this.changeTable = changeTable;
	}

	/// Caller has checked identifier generation and conflict handling for inserts.
	public static @Nullable NonSelectQueryPlan tryBuild(
			EntityPersister target,
			SqmDmlStatement<?> statement,
			DomainParameterXref xref
	) {
		if ( !( target.getMutationQuerySupport() instanceof MutationLog log )
				|| target.hasMultipleTables() || target.getSoftDeleteMapping() != null
				|| !statement.getCteStatements().isEmpty() ) {
			return null;
		}
		final MutationLog.Change change;
		final MutationKind kind;
		if ( statement instanceof SqmUpdateStatement<?> update ) {
			kind = MutationKind.UPDATE;
			final var assigned = SqmMutationStrategyHelper.assignedAttributes( update, target );
			change = log.updateKind( target, assigned );
			if ( change == MutationLog.Change.NONE ) {
				return new SimpleNonSelectQueryPlan( statement, xref );
			}
		}
		else if ( statement instanceof SqmDeleteStatement<?> ) {
			if ( SqmMutationStrategyHelper.hasCollectionTableDeletes( target ) ) {
				return null;
			}
			change = MutationLog.Change.DELETE;
			kind = MutationKind.DELETE;
		}
		else {
			change = MutationLog.Change.CREATE;
			kind = MutationKind.INSERT;
		}
		final var dialect = target.getFactory().getJdbcServices().getDialect();
		if ( dialect.getCteSupport().supports( RETURNING_INTO_INSERT ) ) {
			return new ReturningMutationQueryPlan( target, statement, xref, log, change, null );
		}
		if ( dialect.getMutationSyntaxSupport().supports( kind, MutationSyntaxCapability.CHANGE_TABLE_IN_INSERT ) ) {
			final var image = kind == MutationKind.DELETE ? ChangeTableKind.OLD : ChangeTableKind.FINAL;
			return new ReturningMutationQueryPlan( target, statement, xref, log, change, image );
		}
		return null;
	}

	@Override
	protected MutationStatement prepareMutationStatement(MutationStatement mutation) {
		if ( changeTable != null ) {
			final var source = new ChangeTableReference( changeTable, mutation, "c" );
			final var keys = new QuerySpec( false );
			keys.getFromClause().addRoot( new StandardTableGroup(
					true,
					new NavigablePath( source.getTableExpression() ),
					target,
					null,
					source,
					null,
					target.getFactory()
			) );
			for ( var key : target.getIdentifierTableMapping().getKeyMapping().getKeyColumns() ) {
				final var column = new ColumnReference( source, key.getColumnName(), key.getJdbcMapping() );
				keys.getSelectClause().addSqlSelection( new SqlSelectionImpl( column ) );
			}
			return log.append( keys );
		}
		final var returning = new ArrayList<ColumnReference>();
		final var columns = new ArrayList<CteColumn>();
		for ( var key : target.getIdentifierTableMapping().getKeyMapping().getKeyColumns() ) {
			final var name = key.getColumnName();
			final var mapping = key.getJdbcMapping();
			returning.add( new ColumnReference( mutation.getTargetTable(), name, mapping ) );
			columns.add( new CteColumn( name, mapping ) );
		}
		( (AbstractMutationStatement) mutation ).applyReturningColumns( returning );
		final var changed = new CteTable( "hib_changed", columns );
		final var append = log.append( SqmMutationStrategyHelper.selectReturnedKeys( changed ) );
		append.addCteStatement( new CteStatement( changed, mutation ) );
		return append;
	}

	/// A batch binds parameters outside executeUpdate(). It has no statement
	/// scope in which to allocate and register the identifier of a log entry.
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
	protected int executeUpdate(Interpretation interpretation, DomainQueryExecutionContext context) {
		log.beginStatement( context.getSession() );
		return super.executeUpdate( interpretation, context );
	}

	@Override
	public void afterExecution(SharedSessionContractImplementor session) {
		log.recordChange( change, session );
	}
}
