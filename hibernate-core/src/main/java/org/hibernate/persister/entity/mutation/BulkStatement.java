package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.sql.ast.spi.CteSupport;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.dialect.sql.ast.spi.MutationSyntaxCapability;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.jdbc.Expectation;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.AbstractMutationStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.cte.CteColumn;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.graph.basic.BasicResult;
import org.hibernate.sql.results.internal.RowTransformerSingularReturnImpl;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;
import org.hibernate.type.BasicType;

/// Builds a statement of SQL AST which a state-management strategy executes on
/// behalf of mutation queries, holding the values of its parameters, and
/// executes it.
///
/// @author Gavin King
/// @since 8.1
final class BulkStatement {
	private final SessionFactoryImplementor factory;
	private final TableGroupProducer tableGroupProducer;
	private final JdbcParameterBindingsImpl bindings = new JdbcParameterBindingsImpl( 8 );

	/// @param tableGroupProducer the model part which nominally produces the
	///                           table groups of the subqueries of the statement
	BulkStatement(SessionFactoryImplementor factory, TableGroupProducer tableGroupProducer) {
		this.factory = factory;
		this.tableGroupProducer = tableGroupProducer;
	}

	static NamedTableReference table(String tableName, String alias) {
		return new NamedTableReference( tableName, alias );
	}

	static ColumnReference column(TableReference table, String columnName, JdbcMapping jdbcMapping) {
		return new ColumnReference( table, columnName, false, null, jdbcMapping );
	}

	static ColumnReference column(NamedTableReference table, SelectableMapping mapping) {
		return column( table, mapping.getSelectionExpression(), mapping.getJdbcMapping() );
	}

	static Predicate equal(Expression left, Expression right) {
		return new ComparisonPredicate( left, ComparisonOperator.EQUAL, right );
	}

	static Predicate notEqual(Expression left, Expression right) {
		return new ComparisonPredicate( left, ComparisonOperator.NOT_EQUAL, right );
	}

	static Predicate greaterThan(Expression left, Expression right) {
		return new ComparisonPredicate( left, ComparisonOperator.GREATER_THAN, right );
	}

	static Predicate isNull(Expression expression) {
		return new NullnessPredicate( expression );
	}

	static Predicate not(Predicate predicate) {
		return new NegatedPredicate( predicate );
	}

	static Predicate and(Predicate... predicates) {
		return new Junction( Junction.Nature.CONJUNCTION, List.of( predicates ), null );
	}

	static Predicate or(Predicate... predicates) {
		return new Junction( Junction.Nature.DISJUNCTION, List.of( predicates ), null );
	}

	/// A parameter bound to the given value of the domain type of the given mapping.
	JdbcParameter parameter(@Nullable Object value, JdbcMapping jdbcMapping) {
		final var parameter = new JdbcParameterImpl( jdbcMapping );
		bind( parameter, jdbcMapping.convertToRelationalValue( value ) );
		return parameter;
	}

	/// Binds the given parameter to the given JDBC value, replacing its previous value.
	void bind(JdbcParameter parameter, @Nullable Object jdbcValue) {
		bindings.addBinding(
				parameter,
				new JdbcParameterBindingImpl( parameter.getExpressionType().getSingleJdbcMapping(), jdbcValue )
		);
	}

	/// The given expression, converted to the type of the given column, as it is
	/// when it is assigned to the column.
	Expression cast(Expression expression, SelectableMapping mapping) {
		final var size = mapping.toSize();
		return new SelfRenderingFunctionSqlAstExpression<>(
				"cast",
				(FunctionRenderer) factory.getQueryEngine().getSqmFunctionRegistry().findFunctionDescriptor( "cast" ),
				List.of(
						expression,
						new CastTarget(
								mapping.getJdbcMapping(),
								size.getLength(),
								size.getArrayLength(),
								size.getPrecision(),
								size.getScale()
						)
				),
				null,
				mapping.getJdbcMapping()
		);
	}

	/// Let the translator emulate tuple membership on dialects which need it.
	static Predicate keyIn(List<? extends Expression> key, QuerySpec subquery) {
		final var expression = key.size() == 1 ? key.get( 0 ) : new SqlTuple( key, null );
		return new InSubQueryPredicate( expression, subquery, false );
	}

	/// A query with no selection from the given table.
	QuerySpec from(NamedTableReference table) {
		return from( table, false );
	}

	QuerySpec from(NamedTableReference table, boolean root) {
		final var querySpec = new QuerySpec( root );
		querySpec.getFromClause().addRoot( tableGroup( table ) );
		return querySpec;
	}

	/// Select from the result of another query, giving its columns explicit names.
	QueryPartTableGroup derivedTable(QueryPart source, String alias, List<String> names) {
		return new QueryPartTableGroup(
				new NavigablePath( alias ),
				tableGroupProducer,
				new SelectStatement( source ),
				alias,
				names,
				false,
				true,
				factory
		);
	}

	/// A table group which accepts the joins of optional tables.
	StandardTableGroup tableGroup(NamedTableReference table) {
		return new StandardTableGroup(
				true,
				new NavigablePath( table.getIdentificationVariable() ),
				tableGroupProducer,
				null,
				table,
				false,
				null,
				tableName -> false,
				null,
				factory
		);
	}

	/// Mutations of disjoint rows which may share a snapshot. A statement
	/// that needs the effect of an earlier one must read its RETURNING rows,
	/// or the earlier mutations must be executed separately first.
	final class Mutations {
		private final List<AbstractMutationStatement> statements = new ArrayList<>();
		private final boolean combined;

		Mutations(boolean independent) {
			final var support = factory.getJdbcServices().getDialect().getCteSupport();
			combined = independent
					&& support.supports( CteSupport.MutationFeature.RETURNING_INTO_INSERT )
					&& support.supports( CteSupport.MutationFeature.RETURNING_INTO_CTE )
					&& !support.supports( CteSupport.MutationFeature.SINGLE_MUTATION_PER_TABLE );
		}

		boolean combined() {
			return combined;
		}

		void add(AbstractMutationStatement statement) {
			statements.add( statement );
		}

		/// Exposes the given columns of the preceding mutation to the next.
		NamedTableReference returning(List<ColumnReference> columns, String alias) {
			assert combined;
			final int index = statements.size() - 1;
			statements.get( index ).applyReturningColumns( columns );
			return table( cteName( index ), alias );
		}

		private static String cteName(int index) {
			return "hib_revision" + index;
		}

		void execute(SharedSessionContractImplementor session) {
			if ( combined && statements.size() > 1 ) {
				final int last = statements.size() - 1;
				final var mutation = statements.get( last );
				for ( int i = 0; i < last; i++ ) {
					final var preceding = statements.get( i );
					final List<CteColumn> columns = new ArrayList<>();
					for ( var column : preceding.getReturningColumns() ) {
						columns.add( new CteColumn( column.getColumnExpression(), column.getJdbcMapping() ) );
					}
					final var table = new CteTable( cteName( i ), columns );
					mutation.addCteStatement( new CteStatement( table, preceding ) );
				}
				executeUpdate( mutation, session );
			}
			else {
				for ( var statement : statements ) {
					executeUpdate( statement, session );
				}
			}
			statements.clear();
		}
	}

	boolean supportsUpdateFrom() {
		return factory.getJdbcServices().getDialect().getMutationSyntaxSupport()
				.supports( MutationKind.UPDATE, MutationSyntaxCapability.FROM_CLAUSE );
	}

	FromClause updateFrom(NamedTableReference target, TableGroup source) {
		final var from = new FromClause( 2 );
		from.addRoot( tableGroup( target ) );
		from.addRoot( source );
		return from;
	}

	/// A correlated assignment for a dialect without support for UPDATE FROM.
	SelectStatement selectValue(NamedTableReference source, ColumnReference value, Predicate match) {
		final var select = from( source );
		select.getSelectClause().addSqlSelection( new SqlSelectionImpl( value ) );
		select.applyPredicate( match );
		return new SelectStatement( select );
	}

	/// Joins the given table to the root table of the given query by an outer join.
	static void leftJoin(QuerySpec querySpec, NamedTableReference table, Predicate predicate) {
		( (StandardTableGroup) querySpec.getFromClause().getRoots().get( 0 ) )
				.addTableReferenceJoin( new TableReferenceJoin( false, table, predicate ) );
	}

	/// Restricts rows to those for which the given subquery has a row.
	Predicate exists(QuerySpec subquery, Predicate restriction) {
		subquery.applyPredicate( restriction );
		subquery.getSelectClause().addSqlSelection( new SqlSelectionImpl( one() ) );
		return new ExistsPredicate( subquery, false, booleanType() );
	}

	private QueryLiteral<Integer> one() {
		return new QueryLiteral<>( 1, factory.getTypeConfiguration().getBasicTypeForJavaType( Integer.class ) );
	}

	private BasicType<Boolean> booleanType() {
		return factory.getTypeConfiguration().getBasicTypeForJavaType( Boolean.class );
	}

	/// Translates the given statement for the dialect.
	JdbcOperationQueryMutation translate(MutationStatement statement) {
		return factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.QueryMutation( factory, statement ) )
				.translate( bindings, QueryOptions.NONE );
	}

	/// Executes the given statement.
	///
	/// @return the number of rows it affected
	int executeUpdate(MutationStatement statement, SharedSessionContractImplementor session) {
		return factory.getJdbcServices().getJdbcMutationExecutor().execute(
				translate( statement ),
				bindings,
				sql -> session.getJdbcCoordinator().getStatementPreparer().prepareStatement( sql ),
				(count, preparedStatement) -> {},
				new BaseExecutionContext( session )
		);
	}

	/// Execute repeated single-row mutations with the given bindings after the session has flushed.
	void executeBatch(
			MutationStatement mutation,
			int rows,
			int batchSize,
			Runnable bindNextRow,
			SharedSessionContractImplementor session
	) {
		executeBatch(
				translate( mutation ),
				mutation.getTargetTable().getTableExpression(),
				rows,
				batchSize,
				bindNextRow,
				Expectation.RowCount.INSTANCE,
				session
		);
	}

	void executeBatch(
			JdbcOperationQueryMutation operation,
			String table,
			int rows,
			int batchSize,
			Runnable bindNextRow,
			Expectation expectation,
			SharedSessionContractImplementor session
	) {
		factory.getJdbcServices().getJdbcMutationExecutor().executeBatchAfterFlush(
				operation,
				table,
				rows,
				batchSize,
				() -> {
					bindNextRow.run();
					return bindings;
				},
				expectation,
				new BaseExecutionContext( session )
		);
	}

	/// Check a query or union of queries before allocating a changeset identifier.
	BooleanSupplier existenceCheck(QueryPart source, SharedSessionContractImplementor session) {
		// Some databases don't support UNION in a subquery.
		final var exists = new Junction( Junction.Nature.DISJUNCTION );
		source.visitQuerySpecs( part -> exists.add( new ExistsPredicate( part, false, booleanType() ) ) );
		final var query = new QuerySpec( true );
		query.applyPredicate( exists );
		final var type = factory.getTypeConfiguration().getBasicTypeForJavaType( Integer.class );
		final var check = translate( query, one(), type );
		return () -> !list( check, type, session ).isEmpty();
	}

	/// Returns the values of a single selection of the given query.
	<T> List<T> select(
			QuerySpec query,
			Expression selection,
			BasicType<T> type,
			SharedSessionContractImplementor session
	) {
		return list( translate( query, selection, type ), type, session );
	}

	private JdbcSelect translate(QuerySpec query, Expression selection, BasicType<?> type) {
		query.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, selection ) );
		final var statement = new SelectStatement( query, List.of( new BasicResult<>( 0, null, type ) ) );
		return factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( factory, statement ) )
				.translate( bindings, QueryOptions.NONE );
	}

	private <T> List<T> list(
			JdbcSelect select,
			BasicType<T> type,
			SharedSessionContractImplementor session
	) {
		return factory.getJdbcServices().getJdbcSelectExecutor().list(
				select,
				bindings,
				new BaseExecutionContext( session ),
				RowTransformerSingularReturnImpl.instance(),
				type.getJavaType(),
				ListResultsConsumer.UniqueSemantic.NONE
		);
	}
}
