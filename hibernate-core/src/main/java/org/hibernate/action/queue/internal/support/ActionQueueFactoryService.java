package org.hibernate.action.queue.internal.support;

import org.hibernate.action.queue.spi.ActionQueueFactory;
import org.hibernate.action.queue.spi.QueueType;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.service.Service;

import java.io.Serializable;

import static org.hibernate.action.internal.ActionQueueLogging.ACTION_QUEUE_LOGGER;


/// Service for managing resolution of [ActionQueueFactory] implementation to use.
/// Yes, yes... in many ways a factory-factory... but helps avoid some chicken-egg
/// problems when bootstrapping a SessionFactory.
///
/// @author Steve Ebersole
public record ActionQueueFactoryService(QueueType queueType) implements Service, Serializable {
	public ActionQueueFactoryService(QueueType queueType) {
		this.queueType = queueType;
		ACTION_QUEUE_LOGGER.usingActionQueue( queueType.name() );
	}

	public ActionQueueFactory buildActionQueueFactory(SessionFactoryImplementor sessionFactory) {
		return switch ( queueType ) {
			case LEGACY -> new LegacyActionQueueFactory();
			case GRAPH -> new GraphBasedActionQueueFactory( sessionFactory );
		};
	}
}
