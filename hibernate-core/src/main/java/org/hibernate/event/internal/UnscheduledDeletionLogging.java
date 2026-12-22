package org.hibernate.event.internal;

import jakarta.annotation.Nullable;
import org.hibernate.Internal;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.persister.entity.EntityPersister;
import org.jboss.logging.Logger;

import static org.hibernate.pretty.MessageHelper.infoString;

/// Logging specifically for the case where a deleted entity is being re-persisted due to cascade.
/// This is a specific requirement of JPA.
///
/// @since 8.0
/// @author Steve Ebersole
@SubSystemLogging(
		name = UnscheduledDeletionLogging.NAME,
		description = "Re-persisting, through cascade, an entity which was scheduled for deletion"
)
@Internal
public class UnscheduledDeletionLogging {
	public static final String NAME = SubSystemLogging.BASE + ".lifecycle.unschedule-deletion";

	private static final Logger UNSCHEDULED_DELETION_LOGGER = Logger.getLogger( NAME );

	public static void unschedulingEntityDeletion(
			@Nullable EntityPersister persister,
			@Nullable Object id,
			@Nullable SessionFactoryImplementor factory) {
		if ( UNSCHEDULED_DELETION_LOGGER.isDebugEnabled() ) {
			UNSCHEDULED_DELETION_LOGGER.debugf( "Unscheduling entity deletion %s",
					infoString( persister, id, factory ) );
		}
	}


}
