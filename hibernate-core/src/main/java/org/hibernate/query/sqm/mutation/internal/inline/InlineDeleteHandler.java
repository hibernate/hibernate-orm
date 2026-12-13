package org.hibernate.query.sqm.mutation.internal.inline;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import jakarta.annotation.Nullable;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SoftDeleteMapping;
import org.hibernate.metamodel.mapping.TableDetails;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter;
import org.hibernate.query.sqm.mutation.internal.DeleteHandler;
import org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper;
import org.hibernate.query.sqm.mutation.internal.TableKeyExpressionCollector;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslatorFactory;
import org.hibernate.sql.ast.spi.query.AbstractUpdateOrDeleteStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcMutationExecutor;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.collectionKeyExpression;
import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.createCollectionKeySubQuery;
import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.softDeleteTargets;

/**
 * DeleteHandler for the in-line strategy
 *
 * @author Vlad Mihalcea
 * @author Steve Ebersole
 */
public class InlineDeleteHandler extends AbstractInlineHandler implements DeleteHandler {

	private final List<TableDeleter> tableDeleters;

	protected InlineDeleteHandler(
			MatchingIdRestrictionProducer matchingIdsPredicateProducer,
			SqmDeleteStatement<?> sqmStatement,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer) {
		super( matchingIdsPredicateProducer, sqmStatement, domainParameterXref, context, firstJdbcParameterBindingsConsumer );
		final List<TableDeleter> tableDeleters = new ArrayList<>();

		final SoftDeleteMapping softDeleteMapping = getEntityDescriptor().getSoftDeleteMapping();
		if ( softDeleteMapping != null ) {
			for ( var target : softDeleteTargets( getEntityDescriptor() ) ) {
				tableDeleters.add( createSoftDeleter( target ) );
			}
		}
		else {
			SqmMutationStrategyHelper.visitCollectionTables(
					getEntityDescriptor(),
					attribute -> {
						final var table = attribute.getSeparateCollectionTable();
						if ( table != null && !attribute.getCollectionDescriptor().isCascadeDeleteEnabled() ) {
							final var target = new NamedTableReference( table, DeleteStatement.DEFAULT_ALIAS );
							tableDeleters.add( new TableDeleter(
									new DeleteStatement( target, null ),
									collectionKeyExpression( target, attribute ),
									attribute
							) );
						}
					}
			);
			getEntityDescriptor().visitConstraintOrderedTables(
					(table, keyColumns) -> {
						final var target = new NamedTableReference( table, DeleteStatement.DEFAULT_ALIAS );
						tableDeleters.add( new TableDeleter(
								new DeleteStatement( target, null ),
								keyExpression( target, keyColumns.get() ),
								null
						) );
					}
			);
		}

		this.tableDeleters = tableDeleters;
	}

	private TableDeleter createSoftDeleter(EntityMappingType entityDescriptor) {
		final TableDetails softDeleteTable = entityDescriptor.getSoftDeleteTableDetails();
		final SoftDeleteMapping softDeleteMapping = entityDescriptor.getSoftDeleteMapping();
		assert softDeleteMapping != null;

		final NamedTableReference targetTableReference = new NamedTableReference(
				softDeleteTable.getTableName(),
				DeleteStatement.DEFAULT_ALIAS
		);

		final Assignment softDeleteAssignment = softDeleteMapping.createSoftDeleteAssignment( targetTableReference );
		final UpdateStatement updateStatement = new UpdateStatement(
				targetTableReference,
				Collections.singletonList( softDeleteAssignment ),
				softDeleteMapping.createNonDeletedRestriction( targetTableReference )
		);

		return new TableDeleter(
				updateStatement,
				keyExpression( targetTableReference, softDeleteTable.getKeyDetails()::forEachSelectable ),
				null
		);
	}

	private Expression keyExpression(NamedTableReference table, Consumer<SelectableConsumer> keyColumns) {
		final var collector = new TableKeyExpressionCollector( getEntityDescriptor() );
		keyColumns.accept( (i, column) -> collector.apply( new ColumnReference( table, column ) ) );
		return collector.buildKeyExpression();
	}

	@Override
	public int execute(JdbcParameterBindings jdbcParameterBindings, DomainQueryExecutionContext executionContext) {
		final List<Object> ids = MatchingIdSelectionHelper.selectMatchingIds(
				getMatchingIdsInterpretation(),
				jdbcParameterBindings,
				executionContext
		);

		if ( ids == null || ids.isEmpty() ) {
			return 0;
		}

		final var restrictionProducer = getMatchingIdsPredicateProducer();
		final List<Expression> idExpressions = restrictionProducer.produceIdExpressionList( ids, getEntityDescriptor() );
		final SharedSessionContractImplementor session = executionContext.getSession();
		final SessionFactoryImplementor sessionFactory = session.getFactory();
		final JdbcMutationExecutor jdbcMutationExecutor = sessionFactory.getJdbcServices().getJdbcMutationExecutor();
		final SqmJdbcExecutionContextAdapter executionContextAdapter = SqmJdbcExecutionContextAdapter.omittingLockingAndPaging( executionContext );

		for ( TableDeleter tableDeleter : tableDeleters ) {
			jdbcMutationExecutor.execute(
					createMutation( tableDeleter, idExpressions, executionContextAdapter ),
					JdbcParameterBindings.NO_BINDINGS,
					sql -> session.getJdbcCoordinator().getStatementPreparer().prepareStatement( sql ),
					(integer, preparedStatement) -> {},
					executionContextAdapter
			);
		}

		return ids.size();
	}

	protected record TableDeleter(
			AbstractUpdateOrDeleteStatement statement,
			Expression keyExpression,
			@Nullable PluralAttributeMapping collection
	) {}

	private Predicate createRestriction(
			TableDeleter deleter,
			List<Expression> ids,
			ExecutionContext executionContext) {
		final var producer = getMatchingIdsPredicateProducer();
		final var collection = deleter.collection;
		if ( collection == null || collection.getKeyDescriptor().getTargetPart().isEntityIdentifierMapping() ) {
			return producer.produceRestriction( deleter.keyExpression, ids, executionContext );
		}
		return new InSubQueryPredicate(
				deleter.keyExpression,
				createCollectionKeySubQuery(
						collection,
						getEntityDescriptor(),
						key -> producer.produceRestriction( key, ids, executionContext )
				),
				false
		);
	}

	// For Hibernate Reactive
	protected JdbcOperationQueryMutation createMutation(
			TableDeleter tableDeleter,
			List<Expression> inListExpressions,
			ExecutionContext executionContext) {
		final var restriction = Predicate.combinePredicates(
				tableDeleter.statement.getRestriction(),
				createRestriction( tableDeleter, inListExpressions, executionContext )
		);
		final MutationStatement statement;
		if ( tableDeleter.statement instanceof UpdateStatement updateStatement ) {
			statement = new UpdateStatement(
					updateStatement,
					updateStatement.getTargetTable(),
					updateStatement.getMutationTarget(),
					updateStatement.getFromClause(),
					updateStatement.getAssignments(),
					restriction,
					updateStatement.getReturningColumns()
			);
		}
		else {
			final DeleteStatement deleteStatement = (DeleteStatement) tableDeleter.statement;
			statement = new DeleteStatement(
					deleteStatement,
					deleteStatement.getTargetTable(),
					deleteStatement.getMutationTarget(),
					deleteStatement.getFromClause(),
					restriction,
					deleteStatement.getReturningColumns()
			);
		}
		final SessionFactoryImplementor sessionFactory = executionContext.getSession().getFactory();
		final SqlAstTranslatorFactory sqlAstTranslatorFactory = sessionFactory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory();
		return sqlAstTranslatorFactory.buildTranslator( new SqlAstTranslationRequest.QueryMutation( sessionFactory, statement ) )
				.translate( JdbcParameterBindings.NO_BINDINGS, executionContext.getQueryOptions() );
	}

	// For Hibernate Reactive
	protected List<TableDeleter> getTableDeleters() {
		return tableDeleters;
	}
}
