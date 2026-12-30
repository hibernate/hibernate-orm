package org.hibernate.engine.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.criteria.CriteriaSelect;
import jakarta.persistence.criteria.CriteriaStatement;
import org.hibernate.HibernateException;
import org.hibernate.Session;
import org.hibernate.engine.jdbc.LobCreationContext;
import org.hibernate.engine.jdbc.spi.JdbcCoordinator;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.spi.MutationQueryImplementor;
import org.hibernate.query.spi.SelectionQueryImplementor;
import org.hibernate.resource.jdbc.spi.JdbcSessionOwner;
import org.hibernate.resource.transaction.spi.TransactionCoordinator;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorBuilder;
import org.hibernate.type.descriptor.WrapperOptions;


/**
 * Defines the "internal contract" between {@link Session} and other parts of Hibernate
 * including implementors of {@link org.hibernate.type.Type}, {@link EntityPersister},
 * and {@link org.hibernate.persister.collection.CollectionPersister}.
 * <p>
 * The {@code Session}, via this interface and {@link SharedSessionContractImplementor},
 * implements:
 * <ul>
 *     <li>
 *         {@link JdbcSessionOwner}, and so the session also acts as the orchestrator
 *         of a "JDBC session", and may be used to construct a {@link JdbcCoordinator}.
 *     </li>
 *     <li>
 *         {@link TransactionCoordinatorBuilder.Options}, allowing the session to control
 *         the creation of the {@link TransactionCoordinator} delegate when it is passed
 *         as an argument to
 *         {@link org.hibernate.resource.transaction.spi.TransactionCoordinatorBuilder#buildTransactionCoordinator}
 *     </li>
 *     <li>
 *         {@link LobCreationContext}, and so the session may act as the context for
 *         JDBC LOB instance creation.
 *     </li>
 *     <li>
 *         {@link WrapperOptions}, and so the session may influence the process of binding
 *         and extracting values to and from JDBC, which is performed by implementors of
 *         {@link org.hibernate.type.descriptor.jdbc.JdbcType}.
 *     </li>
 * </ul>
 *
 * See also {@link org.hibernate.event.spi.EventSource} which extends this interface,
 * providing a bridge to the event generation features of {@link org.hibernate.event.spi
 * org.hibernate.event}.
 *
 * @author Gavin King
 * @author Steve Ebersole
 */
public interface SessionImplementor extends Session, SharedSessionContractImplementor {

	@Override
	@Nonnull
	default SessionImplementor getSession() {
		return this;
	}

	@Override
	@Nonnull
	SessionFactoryImplementor getSessionFactory();

	@Override
	@Nonnull
	<T> SelectionQueryImplementor<T> createQuery(@Nonnull CriteriaSelect<T> selectQuery);

	@SuppressWarnings("removal")
	@Override
	@Nonnull
	default MutationQueryImplementor<?> createQuery(@Nonnull CriteriaStatement<?> criteriaStatement) {
		return createMutationQuery( criteriaStatement );
	}

	/**
	 * Get the {@link org.hibernate.action.queue.spi.ActionQueue} associated with this session.
	 * @deprecated This was only used in tests and can be quite safely removed.
	 *             Use {@link org.hibernate.event.spi.EventSource#getActionQueue()}.
	 */
	@Deprecated(since = "7.3", forRemoval = true)
	org.hibernate.action.queue.spi.ActionQueue getActionQueue();

	/**
	 * Called by the graph action queue after all flush actions and the
	 * final JDBC batch have completed successfully.
	 *
	 * @since 8.1
	 */
	default void afterActionsExecuted() {
		if ( !isTransactionInProgress() ) {
			// With no changeset to wait for, revisions are written as soon as the current rows are.
			getHistoryWorkQueue().currentRowsWritten( this );
		}
	}

	/**
	 * Should this session be automatically closed after the current
	 * transaction completes?
	 */
	boolean isAutoCloseSessionEnabled();

	@Override
	@Nonnull
	Object instantiate(@Nonnull EntityPersister persister, @Nullable Object id) throws HibernateException;

	/**
	 * Initiate a flush to force deletion of a re-persisted entity.
	 */
	void forceFlush(@Nonnull EntityEntry e) throws HibernateException;
	/**
	 * Initiate a flush to force deletion of a re-persisted entity.
	 */
	void forceFlush(@Nonnull EntityKey e) throws HibernateException;
}
