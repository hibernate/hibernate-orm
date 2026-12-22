package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.Objects;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.config.spi.StandardConverters;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;

import org.hibernate.query.sqm.mutation.spi.AfterUseAction;


import static org.hibernate.query.sqm.mutation.internal.MutationTableLogging.MUTATION_TABLE_LOGGER;

/**
 * Strategy based on ANSI SQL's definition of a "global temporary table".
 *
 * @author Steve Ebersole
 */
public class GlobalTemporaryTableStrategy {
	public static final String SHORT_NAME = "global_temporary";

	public static final String CREATE_ID_TABLES = "hibernate.query.mutation_strategy.global_temporary.create_tables";
	public static final String DROP_ID_TABLES = "hibernate.query.mutation_strategy.global_temporary.drop_tables";

	private final TemporaryTable temporaryTable;
	private final TemporaryTableStrategy temporaryTableStrategy;
	private final JdbcServices jdbcServices;

	private boolean prepared;
	private boolean dropIdTables;

	public GlobalTemporaryTableStrategy(TemporaryTable temporaryTable, SessionFactoryImplementor sessionFactory) {
		this(
				temporaryTable,
				requireGlobalTemporaryTableStrategy( sessionFactory.getJdbcServices().getDialect() ),
				sessionFactory.getJdbcServices()
		);
	}

	public GlobalTemporaryTableStrategy(
			TemporaryTable temporaryTable,
			TemporaryTableStrategy temporaryTableStrategy,
			JdbcServices jdbcServices) {
		this.temporaryTable = temporaryTable;
		this.temporaryTableStrategy = temporaryTableStrategy;
		this.jdbcServices = jdbcServices;

		if ( temporaryTableStrategy.getTemporaryTableAfterUseAction() == AfterUseAction.DROP ) {
			throw new IllegalArgumentException( "Global-temp ID tables cannot use AfterUseAction.DROP : "
												+ temporaryTable.getTableExpression() );
		}
	}

	protected static TemporaryTableStrategy requireGlobalTemporaryTableStrategy(Dialect dialect) {
		return Objects.requireNonNull( dialect.getGlobalTemporaryTableStrategy(),
				"Dialect does not define a global temporary table strategy: " + dialect.getClass().getSimpleName() );
	}

	public TemporaryTableStrategy getTemporaryTableStrategy() {
		return temporaryTableStrategy;
	}

	public void prepare(MappingModelCreationProcess mappingModelCreationProcess, JdbcConnectionAccess connectionAccess) {
		if ( prepared ) {
			return;
		}
		prepared = true;
		final var creationContext = mappingModelCreationProcess.getCreationContext();
		final var configService = creationContext.getConfigurationService();
		if ( configService.getSetting( CREATE_ID_TABLES, StandardConverters.BOOLEAN, true ) ) {
			MUTATION_TABLE_LOGGER.creatingGlobalTemporaryIdTable( getTemporaryTable().getTableExpression() );
			final var work = new TemporaryTableHelper.TemporaryTableCreationWork( getTemporaryTable(), jdbcServices );
			if ( TemporaryTableHelper.executeDdl(
					creationContext.getServiceRegistry(),
					jdbcServices,
					connectionAccess,
					work::execute,
					MUTATION_TABLE_LOGGER::skippingIdTableCreation
			) ) {
				dropIdTables = configService.getSetting( DROP_ID_TABLES, StandardConverters.BOOLEAN, false );
			}
		}
	}

	public void release(SessionFactoryImplementor sessionFactory, JdbcConnectionAccess connectionAccess) {
		if ( !dropIdTables ) {
			return;
		}
		dropIdTables = false;
		final var table = getTemporaryTable();
		MUTATION_TABLE_LOGGER.droppingGlobalTemporaryIdTable( table.getTableExpression() );
		final var work = new TemporaryTableHelper.TemporaryTableDropWork( table, jdbcServices );
		TemporaryTableHelper.executeDdl(
				sessionFactory,
				connectionAccess,
				work::execute,
				() -> MUTATION_TABLE_LOGGER.skippingGlobalTemporaryIdTableDrop( table.getTableExpression() )
		);
	}

	public TemporaryTable getTemporaryTable() {
		return temporaryTable;
	}

}
