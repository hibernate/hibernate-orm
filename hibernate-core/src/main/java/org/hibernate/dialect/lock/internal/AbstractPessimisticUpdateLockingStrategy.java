package org.hibernate.dialect.lock.internal;

import jakarta.persistence.Timeout;

import org.hibernate.HibernateException;
import org.hibernate.JDBCException;
import org.hibernate.LockMode;
import org.hibernate.StaleObjectStateException;
import org.hibernate.dialect.lock.spi.LockingStrategy;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.Update;

import java.sql.SQLException;

import static org.hibernate.dialect.sql.ast.spi.StandardSqlAstTranslator.renderVersionColumn;
import static org.hibernate.pretty.MessageHelper.infoString;

/**
 * Common implementation of {@link PessimisticReadUpdateLockingStrategy}
 * and {@link PessimisticWriteUpdateLockingStrategy}.
 *
 * @since 7.2
 * @author Steve Ebersole
 */
public abstract class AbstractPessimisticUpdateLockingStrategy implements LockingStrategy {

	private final EntityPersister lockable;
	private final LockMode lockMode;
	private final String sql;

	/**
	 * Construct a locking strategy based on SQL UPDATE statements.
	 *
	 * @param lockable The metadata for the entity to be locked.
	 * @param lockMode Indicates the type of lock to be acquired.  Note that
	 * read-locks are not valid for this strategy.
	 */
	public AbstractPessimisticUpdateLockingStrategy(EntityPersister lockable, LockMode lockMode) {
		this.lockable = lockable;
		this.lockMode = lockMode;
		if ( lockMode.lessThan( LockMode.PESSIMISTIC_READ ) ) {
			throw new HibernateException( "Lock mode " + lockMode
						+ " not valid for locking via 'update' statement" );
		}
		if ( !lockable.isVersioned() ) {
			throw new HibernateException( "Entity '" + lockable.getEntityName()
						+ "' has no version and may not be locked via 'update' statement" );
		}
		this.sql = generateLockString();
	}

	@Override
	public void lock(Object id, Object version, Object object, Timeout timeout, SharedSessionContractImplementor session) {
		try {
			doLock( id, version, session );
		}
		catch (JDBCException e) {
			throw new PessimisticEntityLockException( object, "Could not obtain pessimistic lock", e );
		}
	}

	void doLock(Object id, Object version, SharedSessionContractImplementor session) {
		try {
			final var factory = session.getFactory();
			final var jdbcCoordinator = session.getJdbcCoordinator();
			final var preparedStatement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
			try {
				final var versionType = lockable.getVersionType();
				final var identifierType = lockable.getIdentifierType();

				identifierType.nullSafeSet( preparedStatement, id, 1, session );
				final int offset = 1 + identifierType.getColumnSpan( factory.getRuntimeMetamodels() );
				versionType.nullSafeSet( preparedStatement, version, offset, session );

				final int affected = jdbcCoordinator.getResultSetReturn().executeUpdate( preparedStatement, sql );
				// todo:  should this instead check for exactly one row modified?
				if ( affected < 0 ) {
					final var statistics = factory.getStatistics();
					final String entityName = lockable.getEntityName();
					if ( statistics.isStatisticsEnabled() ) {
						statistics.optimisticFailure( entityName );
					}
					throw new StaleObjectStateException( entityName, id );
				}

			}
			finally {
				jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( preparedStatement );
				jdbcCoordinator.afterStatementExecution();
			}
		}
		catch ( SQLException e ) {
			throw session.getJdbcServices().getSqlExceptionHelper().convert(
					e,
					"could not lock: " + infoString( lockable, id, session.getFactory() ),
					sql
			);
		}
	}

	protected String generateLockString() {
		final var factory = lockable.getFactory();
		final var update = new Update( factory );
		update.setTableName( lockable.getRootTableName() );
		// Acquire the lock without changing the stored representation of the version.
		update.addAssignment( lockable.getVersionColumnName(), lockable.getVersionColumnName() );
		update.addRestriction( lockable.getRootTableIdentifierColumnNames() );
		update.addRestriction( renderVersionColumn( lockable ) );
		lockable.getRowLocator()
				.applyNullRestrictions( lockable.getRootTableName(), update::addColumnIsNullRestriction );
		if ( factory.getSessionFactoryOptions().isCommentsEnabled() ) {
			update.setComment( lockMode + " lock " + lockable.getEntityName() );
		}
		return update.toStatementString();
	}

	protected LockMode getLockMode() {
		return lockMode;
	}
}
