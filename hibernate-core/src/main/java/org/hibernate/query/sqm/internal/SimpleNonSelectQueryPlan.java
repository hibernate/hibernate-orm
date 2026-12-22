package org.hibernate.query.sqm.internal;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import jakarta.annotation.Nullable;
import org.hibernate.action.internal.BulkOperationCleanupAction;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.persister.state.spi.StatementMutationSupport;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.NonSelectQueryPlan;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.spi.SqmParameterMappingModelResolutionAccess;
import org.hibernate.query.sqm.sql.spi.SqmTranslation;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.query.sqm.tree.spi.SqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcParametersList;

import java.util.List;
import java.util.Map;

import static org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter.omittingLockingAndPaging;
import static org.hibernate.query.sqm.internal.SqmUtil.generateJdbcParamsXref;


/**
 * @since 7.1
 */
public class SimpleNonSelectQueryPlan implements NonSelectQueryPlan {
	private final SqmDmlStatement<?> statement;
	private final DomainParameterXref domainParameterXref;
	private final @Nullable StatementMutationSupport insertSupport;

	private volatile CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> interpretation;

	public SimpleNonSelectQueryPlan(SqmDmlStatement<?> statement, DomainParameterXref domainParameterXref) {
		this( statement, domainParameterXref, null );
	}

	public SimpleNonSelectQueryPlan(
			SqmDmlStatement<?> statement,
			DomainParameterXref domainParameterXref,
			@Nullable StatementMutationSupport insertSupport
	) {
		this.statement = statement;
		this.domainParameterXref = domainParameterXref;
		this.insertSupport = insertSupport;
	}

	// For Hibernate Reactive
	protected SqmDmlStatement<?> getStatement() {
		return statement;
	}

	/**
	 * Interpret the statement for execution as a {@link org.hibernate.Batch}.
	 * Nothing is executed, and the interpretation cached by this plan is
	 * neither consulted nor replaced, since an interpretation for a batch must
	 * be built from parameter bindings with no bound values.
	 *
	 * @param context a context whose parameter bindings have no bound values
	 * @param lookupAssociationKeys whether a unique key referenced by an association
	 *        must be looked up by identifier instead of being read from a bound entity
	 */
	public BatchInterpretation interpretForBatch(DomainQueryExecutionContext context, boolean lookupAssociationKeys) {
		final var built = buildInterpretation(
				statement,
				lookupAssociationKeys ? domainParameterXref.lookingUpAssociationKeys() : domainParameterXref,
				context
		);
		return new BatchInterpretation( statement, built.interpretation(), getPrecedingOperations() );
	}

	/**
	 * Create the JDBC parameter bindings for one row of a {@link org.hibernate.Batch}.
	 *
	 * @param interpretation an interpretation obtained from {@link #interpretForBatch}
	 * @param context a context holding the parameter bindings of the row
	 */
	public JdbcParameterBindings createJdbcParameterBindingsForBatch(
			CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> interpretation,
			DomainQueryExecutionContext context) {
		return createJdbcParameterBindings( interpretation, context );
	}

	/**
	 * Any operations which must be executed before the main operation of the
	 * most recently built interpretation, using the same parameter bindings.
	 */
	protected List<JdbcOperationQueryMutation> getPrecedingOperations() {
		return List.of();
	}

	/**
	 * The interpretation of a statement for execution as a {@link org.hibernate.Batch}.
	 *
	 * @param statement the SQM statement
	 * @param interpretation the interpretation, holding the main operation
	 * @param precedingOperations operations to execute before the main operation
	 */
	public record BatchInterpretation(
			SqmDmlStatement<?> statement,
			CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> interpretation,
			List<JdbcOperationQueryMutation> precedingOperations) {
	}

	@Override
	public int executeUpdate(DomainQueryExecutionContext context) {
		return executeUpdate( getInterpretation( context ), context );
	}

	protected int executeUpdate(Interpretation interpretation, DomainQueryExecutionContext context) {
		BulkOperationCleanupAction.schedule( context.getSession(), statement );
		final int rows = execute(
				interpretation.interpretation,
				interpretation.jdbcParameterBindings,
				omittingLockingAndPaging( context )
		);
		if ( rows != 0 ) {
			afterExecution( context.getSession() );
		}
		return rows;
	}

	public void afterExecution(SharedSessionContractImplementor session) {
		if ( insertSupport != null ) {
			insertSupport.afterInsert( null, session );
		}
	}

	protected int execute(
			CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> sqmInterpretation,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext) {
		final var session = executionContext.getSession();
		return session.getFactory().getJdbcServices().getJdbcMutationExecutor().execute(
				sqmInterpretation.jdbcOperation(),
				jdbcParameterBindings,
				sql -> session
						.getJdbcCoordinator()
						.getStatementPreparer()
						.prepareStatement( sql ),
				(integer, preparedStatement) -> {},
				executionContext
		);
	}

	private JdbcParameterBindings createJdbcParameterBindings(
			CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> sqmInterpretation,
			DomainQueryExecutionContext executionContext) {
		return SqmUtil.createJdbcParameterBindings(
				executionContext.getQueryParameterBindings(),
				sqmInterpretation.parameterXrefOr( domainParameterXref ),
				sqmInterpretation.jdbcParamsXref(),
				new SqmParameterMappingModelResolutionAccess() {
					//this is pretty ugly!
					@Override @SuppressWarnings("unchecked")
					public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
						return (MappingModelExpressible<T>) sqmInterpretation.sqmParameterMappingModelTypes().get(parameter);
					}
				},
				executionContext.getSession()
		);
	}

	protected SqmTranslation<? extends MutationStatement> buildTranslation(
			SqmDmlStatement<?> sqm,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext executionContext) {
		final var sessionFactory = executionContext.getSession().getFactory();
		return sessionFactory.getQueryEngine().getSqmTranslatorFactory()
						.createMutationTranslator(
								new SqmTranslationRequest.Mutation(
										sqm,
										executionContext.getQueryOptions(),
										domainParameterXref,
										executionContext.getQueryParameterBindings(),
										executionContext.getSession().getLoadQueryInfluencers(),
										sessionFactory.getSqlTranslationEngine()
								)
						)
						.translate();
	}

	// For Hibernate Reactive
	protected Interpretation getInterpretation(DomainQueryExecutionContext context) {
		Interpretation builtInterpretation = null;
		CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> localCopy = interpretation;

		if ( localCopy == null || !localCopy.matches( context.getQueryParameterBindings() ) ) {
			synchronized ( this ) {
				localCopy = interpretation;
				if ( localCopy == null || !localCopy.matches( context.getQueryParameterBindings() ) ) {
					builtInterpretation = buildInterpretation( statement, domainParameterXref, context );
					localCopy = builtInterpretation.interpretation;
					interpretation = builtInterpretation.interpretation;
				}
				else {
					builtInterpretation = updateInterpretation( localCopy, context );
				}
			}
		}
		else {
			builtInterpretation = updateInterpretation( localCopy, context );
		}

		return builtInterpretation != null ? builtInterpretation
				: new Interpretation( localCopy, createJdbcParameterBindings( localCopy, context ) );
	}

	private @Nullable Interpretation updateInterpretation(
			CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> localCopy,
			DomainQueryExecutionContext context) {
		Interpretation builtInterpretation = null;
		if ( localCopy.jdbcOperation().dependsOnParameterBindings() ) {
			final var jdbcParameterBindings = createJdbcParameterBindings( localCopy, context );
			// If the translation depends on the limit or lock options, we have to rebuild the JdbcSelect
			// We could avoid this by putting the lock options into the cache key
			if ( !localCopy.jdbcOperation()
					.isCompatibleWith( jdbcParameterBindings, context.getQueryOptions() ) ) {
				builtInterpretation = buildInterpretation(
						localCopy.statement(),
						localCopy.jdbcParamsXref(),
						localCopy.sqmParameterMappingModelTypes(),
						jdbcParameterBindings,
						context
				).withParameterXref( localCopy.domainParameterXref() );
				interpretation = builtInterpretation.interpretation;
			}
			else {
				builtInterpretation = new Interpretation( localCopy, jdbcParameterBindings );
			}
		}
		return builtInterpretation;
	}

	// For Hibernate Reactive
	protected record Interpretation(
			CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> interpretation,
			JdbcParameterBindings jdbcParameterBindings
	) {
		Interpretation withParameterXref(DomainParameterXref xref) {
			return new Interpretation(
					new CacheableSqmInterpretation<>( interpretation.statement(), interpretation.jdbcOperation(),
							interpretation.jdbcParamsXref(), interpretation.sqmParameterMappingModelTypes(), xref ),
					jdbcParameterBindings );
		}
	}

	protected Interpretation buildInterpretation(
			SqmDmlStatement<?> sqm,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext executionContext) {
		final var session = executionContext.getSession();

		domainParameterXref = domainParameterXref.forTranslation();
		final var sqmInterpretation = buildTranslation( sqm, domainParameterXref, executionContext );
		final var mutation = prepareMutationStatement( sqmInterpretation.getSqlAst() );
		final var jdbcParamsXref =
				generateJdbcParamsXref( domainParameterXref, sqmInterpretation::getJdbcParamsBySqmParam );
		final var parameterModelTypeResolutions =
				sqmInterpretation.getSqmParameterMappingModelTypeResolutions();

		final var jdbcParameterBindings = SqmUtil.createJdbcParameterBindings(
				executionContext.getQueryParameterBindings(),
				domainParameterXref,
				jdbcParamsXref,
				new SqmParameterMappingModelResolutionAccess() {
					@Override
					@SuppressWarnings("unchecked")
					public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
						return (MappingModelExpressible<T>)
								parameterModelTypeResolutions.get( parameter );
					}
				},
				session
		);
		return buildInterpretation(
				mutation,
				jdbcParamsXref,
				parameterModelTypeResolutions,
				jdbcParameterBindings,
				executionContext
		).withParameterXref( domainParameterXref );
	}

	/// Apply state management to the SQL AST before translating and caching it.
	protected MutationStatement prepareMutationStatement(MutationStatement mutation) {
		if ( insertSupport != null ) {
			insertSupport.applyInsertValues( (InsertSelectStatement) mutation );
		}
		return mutation;
	}

	protected Interpretation buildInterpretation(
			MutationStatement mutationStatement,
			Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref,
			Map<SqmParameter<?>, MappingModelExpressible<?>> parameterModelTypeResolutions,
			JdbcParameterBindings jdbcParameterBindings,
			DomainQueryExecutionContext executionContext) {
		final var sessionFactory = executionContext.getSession().getFactory();
		final var mutationTranslator =
				sessionFactory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
						.buildTranslator( new SqlAstTranslationRequest.QueryMutation( sessionFactory, mutationStatement ) );
		return new Interpretation(
				new CacheableSqmInterpretation<>(
						mutationStatement,
						mutationTranslator.translate( jdbcParameterBindings,
								executionContext.getQueryOptions() ),
						jdbcParamsXref,
						parameterModelTypeResolutions
				),
				jdbcParameterBindings
		);
	}

}
