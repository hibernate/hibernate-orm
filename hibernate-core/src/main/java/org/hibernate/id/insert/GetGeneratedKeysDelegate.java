package org.hibernate.id.insert;

import jakarta.annotation.Nullable;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.dialect.jdbc.spi.InsertSelectExecution;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.group.PreparedStatementDetails;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.EventType;
import org.hibernate.generator.values.GeneratedValues;
import org.hibernate.jdbc.Expectation;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.spi.mutation.jdbc.PreparableMutationOperation;
import org.hibernate.sql.ast.spi.model.builder.TableInsertBuilderStandard;
import org.hibernate.sql.ast.spi.model.builder.TableMutationBuilder;
import org.hibernate.sql.ast.spi.model.builder.TableUpdateBuilderStandard;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import static java.sql.Statement.RETURN_GENERATED_KEYS;
import static org.hibernate.engine.jdbc.mutation.internal.ModelMutationHelper.identifiedResultsCheck;
import static org.hibernate.generator.values.internal.GeneratedValuesHelper.getActualGeneratedModelPart;
import static org.hibernate.generator.values.internal.GeneratedValuesHelper.getGeneratedValues;
import static org.hibernate.internal.util.StringHelper.EMPTY_STRINGS;
import static org.hibernate.internal.util.StringHelper.unquote;

/**
 * Delegate for dealing with generated values using the JDBC3 method
 * {@link PreparedStatement#getGeneratedKeys()}.
 * <p>
 * Supports both {@link EventType#INSERT insert} and {@link EventType#UPDATE update} statements.
 *
 * @author Andrea Boriero
 */
public class GetGeneratedKeysDelegate extends AbstractReturningDelegate {
	private final String[] columnNames;

	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	public GetGeneratedKeysDelegate(
			EntityPersister persister,
			boolean inferredKeys,
			EventType timing) {
		super( persister, timing, !inferredKeys, false );

		if ( inferredKeys ) {
			columnNames = null;
		}
		else {
			final var resultBuilders = jdbcValuesMappingProducer.getResultBuilders();
			final List<String> columnNamesList = new ArrayList<>( resultBuilders.size() );
			final boolean unquote = dialect().getGeneratedValuesSupport().unquoteGeneratedKeyColumnNames();
			for ( var resultBuilder : resultBuilders ) {
				final String columnName =
						getActualGeneratedModelPart( resultBuilder.getModelPart() )
								.getSelectionExpression();
				columnNamesList.add( unquote ? unquote( columnName, dialect() ) : columnName );
			}
			columnNames = columnNamesList.toArray( EMPTY_STRINGS );
		}
	}

	@Override
	public TableMutationBuilder<?> createTableMutationBuilder(
			Expectation expectation,
			SessionFactoryImplementor factory) {
		final var identifierTableMapping = persister.getIdentifierTableMapping();
		return getTiming() == EventType.INSERT
				? new TableInsertBuilderStandard( persister, identifierTableMapping, factory )
				: new TableUpdateBuilderStandard<>( persister, identifierTableMapping, factory );
	}

	@Override
	public PreparedStatement prepareStatement(String sql, SharedSessionContractImplementor session) {
		var preparer = session.getJdbcCoordinator().getMutationStatementPreparer();
		return columnNames == null
				? preparer.prepareStatement( sql, RETURN_GENERATED_KEYS )
				: preparer.prepareStatement( sql, columnNames );
	}

	@Override
	public GeneratedValues performMutation(
			PreparedStatementDetails statementDetails,
			JdbcValueBindings jdbcValueBindings,
			Object entity,
			SharedSessionContractImplementor session) {
		final String sql = statementDetails.getSqlString();
		session.getJdbcServices().getSqlStatementLogger().logStatement( sql );
		session.getJdbcSessionContext().getStatementObserver().performingSql( sql, -1 );
		try {
			final var preparedStatement = statementDetails.resolveStatement();
			jdbcValueBindings.beforeStatement( statementDetails );
			final int rowCount = session.getJdbcCoordinator().getResultSetReturn().executeUpdate( preparedStatement, sql );
			if ( getTiming() == EventType.UPDATE ) {
				identifiedResultsCheck( statementDetails, rowCount, -1, persister,
						persister.getIdentifier( entity, session ), session.getFactory() );
			}
			return extractGeneratedValues( session, preparedStatement, sql,
					() -> String.format( Locale.ROOT,
							"Unable to extract generated key for '%s'",
							persister.getNavigableRole().getFullPath() ) );
		}
		finally {
			if ( statementDetails.getStatement() != null ) {
				statementDetails.releaseStatement( session );
			}
			jdbcValueBindings.afterStatement( statementDetails.getMutatingTableDetails() );
		}
	}

	@Override
	public boolean supportsBulkInsertGeneratedKeys() {
		return columnNames == null && supportsInsertSelect()
				&& dialect().getIdentityColumnSupport().supportsBulkInsertGeneratedKeys();
	}

	@Override
	public boolean supportsInsertSelect() {
		return dialect().supports( InsertSelectExecution.GENERATED_KEYS );
	}

	@Override
	public GeneratedValues performGraphMutation(
			FlushOperation operation,
			Object entity,
			SharedSessionContractImplementor session) {
		final var jdbcOperation = (PreparableMutationOperation) operation.getJdbcOperation();
		final var sql = jdbcOperation.getSqlString();
		session.getJdbcServices().getSqlStatementLogger().logStatement( sql );

		final var preparer = session.getJdbcCoordinator().getStatementPreparer();
		final var preparedStatement = columnNames == null
				? preparer.prepareStatement( sql, RETURN_GENERATED_KEYS )
				: preparer.prepareStatement( sql, columnNames );
		try {
			final var valueBindings = new org.hibernate.action.queue.spi.bind.JdbcValueBindings(
					operation.getMutatingTableDescriptor(),
					jdbcOperation
			);

			operation.getBindPlan().bindValues( valueBindings, operation, session );
			valueBindings.beforeStatement( preparedStatement, session );

			final int rowCount = session.getJdbcCoordinator().getResultSetReturn().executeUpdate( preparedStatement, sql );
			if ( rowCount == 0 ) {
				checkUnmatchedRow( operation, preparedStatement, sql, session );
			}
			else if ( getTiming() == EventType.UPDATE ) {
				operation.checkResult( rowCount, preparedStatement, -1, sql, session.getFactory() );
			}
			return extractGeneratedValues( session, preparedStatement, sql,
					() -> String.format( Locale.ROOT,
							"Unable to extract generated key for '%s'",
							persister.getNavigableRole().getFullPath() ) );
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper().convert(
					e,
					"Unable to check update outcome",
					sql
			);
		}
		finally {
			session.getJdbcCoordinator().getLogicalConnection().getResourceRegistry().release( preparedStatement );
			session.getJdbcCoordinator().afterStatementExecution();
		}
	}

	@Override
	public GeneratedValues executeAndExtractReturning(
			String sql,
			PreparedStatement preparedStatement,
			SharedSessionContractImplementor session) {
		session.getJdbcCoordinator().getResultSetReturn().executeUpdate( preparedStatement, sql );
		return extractGeneratedValues( session, preparedStatement, sql,
				() -> "Unable to extract generated keys from ResultSet" );
	}

	private @Nullable GeneratedValues extractGeneratedValues(
			SharedSessionContractImplementor session,
			PreparedStatement preparedStatement,
			String sql,
			Supplier<String> message) {
		final var jdbcServices = session.getJdbcServices();
		final var jdbcCoordinator = session.getJdbcCoordinator();
		try {
			final var resultSet = preparedStatement.getGeneratedKeys();
			try {
				return getGeneratedValues( resultSet, preparedStatement, persister, getTiming(), session );
			}
			catch (SQLException e) {
				throw jdbcServices.getSqlExceptionHelper().convert( e, message.get(), sql );
			}
			finally {
				if ( resultSet != null ) {
					jdbcCoordinator.getLogicalConnection().getResourceRegistry()
							.release( resultSet, preparedStatement );
				}
			}
		}
		catch (SQLException e) {
			throw jdbcServices.getSqlExceptionHelper().convert(
					e,
					"Unable to extract generated keys from ResultSet",
					sql
			);
		}
	}
}
