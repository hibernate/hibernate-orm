package org.hibernate.id.insert;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.action.queue.internal.exec.PropertyRefBindings;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.engine.jdbc.mutation.group.PreparedStatementDetails;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.dialect.generated.spi.GeneratedValuesSupport;
import org.hibernate.generator.EventType;
import org.hibernate.generator.values.GeneratedValues;
import org.hibernate.generator.values.GeneratedValuesMutationDelegate;
import org.hibernate.generator.values.internal.TableUpdateReturningBuilder;
import org.hibernate.jdbc.Expectation;
import org.hibernate.metamodel.mapping.BasicEntityIdentifierMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.builder.TableMutationBuilder;
import org.hibernate.sql.spi.mutation.jdbc.PreparableMutationOperation;

import static java.sql.Statement.NO_GENERATED_KEYS;
import static org.hibernate.engine.jdbc.mutation.internal.ModelMutationHelper.identifiedResultsCheck;
import static org.hibernate.generator.values.internal.GeneratedValuesHelper.getActualGeneratedModelPart;
import static org.hibernate.generator.values.internal.GeneratedValuesHelper.getGeneratedValues;

/**
 * Delegate for dealing with generated values where the dialect supports
 * returning the generated column directly from the mutation statement.
 * <p>
 * Supports both {@link EventType#INSERT insert} and {@link EventType#UPDATE update} statements.
 *
 * @see org.hibernate.generator.OnExecutionGenerator
 * @see GeneratedValuesMutationDelegate
 */
public class InsertReturningDelegate extends AbstractReturningDelegate {
	private final MutatingTableReference tableReference;
	private final List<ColumnReference> generatedColumns;

	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	public InsertReturningDelegate(EntityPersister persister, EventType timing) {
		super( persister, timing, true,
				persister.getFactory().getJdbcServices().getDialect()
						.getGeneratedValuesSupport()
						.supports( GeneratedValuesSupport.Capability.INSERT_RETURNING_ROW_ID ) );
		tableReference = new MutatingTableReference( persister.getIdentifierTableMapping() );
		generatedColumns = determineGeneratedColumns();
	}

	public InsertReturningDelegate(
			EntityPersister persister,
			EventType timing,
			List<? extends ModelPart> generatedProperties) {
		super( persister, timing, true,
				persister.getFactory().getJdbcServices().getDialect()
						.getGeneratedValuesSupport()
						.supports( GeneratedValuesSupport.Capability.INSERT_RETURNING_ROW_ID ),
				generatedProperties );
		tableReference = new MutatingTableReference( persister.getIdentifierTableMapping() );
		generatedColumns = determineGeneratedColumns();
	}

	private List<ColumnReference> determineGeneratedColumns() {
		return jdbcValuesMappingProducer.getResultBuilders().stream()
				.map( builder -> new ColumnReference( tableReference, getActualGeneratedModelPart( builder.getModelPart() ) ) )
				.toList();
	}

	@Override
	public List<ColumnReference> getReturningColumns() {
		return generatedColumns;
	}

	@Override
	public TableMutationBuilder<?> createTableMutationBuilder(
			Expectation expectation,
			SessionFactoryImplementor sessionFactory) {
		return getTiming() == EventType.INSERT
				? new TableInsertReturningBuilder( persister, tableReference, generatedColumns, sessionFactory )
				: new TableUpdateReturningBuilder( persister, tableReference, generatedColumns, sessionFactory );
	}

	@Override
	public GeneratedValues performGraphMutation(FlushOperation operation, Object entity, SharedSessionContractImplementor session) {
		final var row = PropertyRefBindings.bindRow( operation, session );
		final String sql = row.operation().getSqlString();
		session.getJdbcServices().getSqlStatementLogger().logStatement( sql );
		final var statement = prepareStatement( sql, session );
		try {
			row.beforeStatement( statement, session );
			if ( !row.operation().requiresMatchedRow() ) {
				return executeAndExtractReturning( sql, statement, session, operation );
			}
			return executeAndExtractReturning( sql, statement, session, () -> {
				row.verifyReferencedRows( session );
				checkEmptyResult( operation, statement, sql, session );
			} );
		}
		finally {
			session.getJdbcCoordinator().getLogicalConnection().getResourceRegistry().release( statement );
			session.getJdbcCoordinator().afterStatementExecution();
		}
	}

	@Override
	protected GeneratedValues executeAndExtractReturning(
			String sql,
			PreparedStatement preparedStatement,
			SharedSessionContractImplementor session) {
		return executeAndExtractReturning( sql, preparedStatement, session, (Runnable) null );
	}

	@Override
	protected GeneratedValues executeAndExtractReturning(
			String sql,
			PreparedStatement preparedStatement,
			SharedSessionContractImplementor session,
			FlushOperation operation) {
		return executeAndExtractReturning( sql, preparedStatement, session,
				() -> checkEmptyResult( operation, preparedStatement, sql, session ) );
	}

	private void checkEmptyResult(FlushOperation operation, PreparedStatement statement, String sql,
			SharedSessionContractImplementor session) {
		if ( getTiming() == EventType.UPDATE ) {
			try {
				final var checker = operation.getOperationResultChecker();
				if ( checker != null ) {
					checker.checkResult( 0, statement, -1, sql, session.getFactory() );
				}
				else {
					((PreparableMutationOperation) operation.getJdbcOperation()).getExpectation()
							.verifyOutcome( 0, statement, -1, sql );
				}
			}
			catch (SQLException e) {
				throw session.getJdbcServices().getSqlExceptionHelper().convert( e, "Unable to check update outcome", sql );
			}
		}
	}

	@Override
	protected GeneratedValues executeAndExtractReturning(
			String sql,
			PreparedStatement preparedStatement,
			SharedSessionContractImplementor session,
			PreparedStatementDetails statementDetails,
			Object entity) {
		return executeAndExtractReturning( sql, preparedStatement, session,
				getTiming() == EventType.UPDATE
						? () -> identifiedResultsCheck( statementDetails, 0, -1, persister,
								persister.getIdentifier( entity, session ), session.getFactory() )
						: null );
	}

	private GeneratedValues executeAndExtractReturning(
			String sql,
			PreparedStatement preparedStatement,
			SharedSessionContractImplementor session,
			Runnable emptyResultHandler) {
		final var resultSet =
				session.getJdbcCoordinator().getResultSetReturn()
						.execute( preparedStatement, sql );
		try {
			return getGeneratedValues( resultSet, preparedStatement, persister, getTiming(), session, emptyResultHandler );
		}
		catch (SQLException sqle) {
			throw session.getJdbcServices().getSqlExceptionHelper().convert(
					sqle,
					"Unable to extract generated keys from ResultSet",
					sql
			);
		}
	}

	@Override
	public String prepareIdentifierGeneratingInsert(String insertSQL) {
		final var identifierMapping =
				(BasicEntityIdentifierMapping)
						persister.getRootEntityDescriptor().getIdentifierMapping();
		return dialect().getIdentityColumnSupport()
				.appendIdentitySelectToInsert( identifierMapping.getSelectionExpression(), insertSQL );
	}

	@Override
	public PreparedStatement prepareStatement(String sql, SharedSessionContractImplementor session) {
		return session.getJdbcCoordinator().getMutationStatementPreparer()
				.prepareStatement( sql, NO_GENERATED_KEYS );
	}
}
