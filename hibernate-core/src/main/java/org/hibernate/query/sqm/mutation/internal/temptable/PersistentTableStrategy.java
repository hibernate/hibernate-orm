package org.hibernate.query.sqm.mutation.internal.temptable;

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
 * This is a strategy that mimics temporary tables for databases which do not support
 * temporary tables.  It follows a pattern similar to the ANSI SQL definition of global
 * temporary table using a "session id" column to segment rows from the various sessions.
 *
 * @author Steve Ebersole
 */
public abstract class PersistentTableStrategy {
	public static final String SHORT_NAME = "persistent";

	public static final String CREATE_ID_TABLES = "hibernate.query.mutation_strategy.persistent.create_tables";

	public static final String DROP_ID_TABLES = "hibernate.query.mutation_strategy.persistent.drop_tables";

	public static final String SCHEMA = "hibernate.query.mutation_strategy.persistent.schema";

	public static final String CATALOG = "hibernate.query.mutation_strategy.persistent.catalog";

	private final TemporaryTable temporaryTable;
	private final TemporaryTableStrategy temporaryTableStrategy;
	private final JdbcServices jdbcServices;

	private boolean prepared;

	private boolean dropIdTables;

	public PersistentTableStrategy(
			TemporaryTable temporaryTable,
			SessionFactoryImplementor sessionFactory) {
		this(
				temporaryTable,
				sessionFactory.getJdbcServices().getDialect().getPersistentTemporaryTableStrategy(),
				sessionFactory.getJdbcServices()
		);
	}

	public PersistentTableStrategy(
			TemporaryTable temporaryTable,
			TemporaryTableStrategy temporaryTableStrategy,
			JdbcServices jdbcServices) {
		this.temporaryTable = temporaryTable;
		this.temporaryTableStrategy = temporaryTableStrategy;
		this.jdbcServices = jdbcServices;

		if ( temporaryTableStrategy.getTemporaryTableAfterUseAction() == AfterUseAction.DROP ) {
			throw new IllegalArgumentException( "Persistent ID tables cannot use AfterUseAction.DROP : " + temporaryTable.getTableExpression() );
		}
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
			MUTATION_TABLE_LOGGER.creatingPersistentIdTable( getTemporaryTable().getTableExpression() );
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
		MUTATION_TABLE_LOGGER.droppingPersistentIdTable( table.getTableExpression() );
		final var work = new TemporaryTableHelper.TemporaryTableDropWork( table, jdbcServices );
		TemporaryTableHelper.executeDdl(
				sessionFactory,
				connectionAccess,
				work::execute,
				() -> MUTATION_TABLE_LOGGER.skippingPersistentIdTableDrop( table.getTableExpression() )
		);
	}

	public TemporaryTable getTemporaryTable() {
		return temporaryTable;
	}

}
