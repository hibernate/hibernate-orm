package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.Objects;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.config.spi.StandardConverters;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;

import org.hibernate.query.sqm.mutation.spi.AfterUseAction;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.query.internal.QueryLogging.QUERY_MESSAGE_LOGGER;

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
	private final SessionFactoryImplementor sessionFactory;

	private boolean prepared;
	private boolean dropIdTables;

	public GlobalTemporaryTableStrategy(TemporaryTable temporaryTable, SessionFactoryImplementor sessionFactory) {
		this.temporaryTable = temporaryTable;
		this.sessionFactory = sessionFactory;
		final TemporaryTableStrategy temporaryTableStrategy = requireGlobalTemporaryTableStrategy( sessionFactory.getJdbcServices().getDialect() );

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
		return castNonNull( sessionFactory.getJdbcServices().getDialect().getGlobalTemporaryTableStrategy() );
	}

	public void prepare(MappingModelCreationProcess mappingModelCreationProcess, JdbcConnectionAccess connectionAccess) {
		if ( prepared ) {
			return;
		}

		prepared = true;

		final var configService = mappingModelCreationProcess.getCreationContext()
				.getBootstrapContext().getServiceRegistry()
				.requireService( ConfigurationService.class );
		if ( configService.getSetting( CREATE_ID_TABLES, StandardConverters.BOOLEAN, true ) ) {
			QUERY_MESSAGE_LOGGER.creatingGlobalTemporaryIdTable( getTemporaryTable().getTableExpression() );
			final var work = new TemporaryTableHelper.TemporaryTableCreationWork( getTemporaryTable(), sessionFactory );
			if ( TemporaryTableHelper.executeDdl(
					sessionFactory,
					connectionAccess,
					work::execute,
					QUERY_MESSAGE_LOGGER::idTableConnectionUnavailable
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
		QUERY_MESSAGE_LOGGER.droppingGlobalTemporaryIdTable( table.getTableExpression() );
		final var work = new TemporaryTableHelper.TemporaryTableDropWork( table, sessionFactory );
		TemporaryTableHelper.executeDdl(
				sessionFactory,
				connectionAccess,
				work::execute,
				() -> QUERY_MESSAGE_LOGGER.unableToDropGlobalTemporaryIdTable( table.getTableExpression() )
		);
	}

	public TemporaryTable getTemporaryTable() {
		return temporaryTable;
	}

	public SessionFactoryImplementor getSessionFactory() {
		return sessionFactory;
	}
}
