package org.hibernate.cascade.internal;

import org.hibernate.Internal;
import org.hibernate.cascade.spi.CascadingAction;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Cascading of operations to associated entities and collections, including orphan removal.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 530000, max = 534999)
@ValidIdRange(min = 530001, max = 530099)
@SubSystemLogging(
		name = CascadeLogging.NAME,
		description = "Cascading of operations to associated entities and collections, including orphan removal"
)
@Internal
public interface CascadeLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".cascade";

	CascadeLogging CASCADE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CascadeLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Processing cascade %s for entity '%s'")
	void processingEntityCascade(CascadingAction<?> action, String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Cascading %s to child entity '%s'")
	void cascadingToChildEntity(CascadingAction<?> delete, String childEntityName);

	@LogMessage(level = TRACE)
	@Message(id = 530001, value = "Deleting orphaned child entity instance: %s")
	void deletingToOneOrphan(String info);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Cascading %s to collection '%s'")
	void cascadingToCollection(CascadingAction<?> delete, String collectionRole);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Done cascading %s to collection '%s'")
	void collectionCascadeCompleted(CascadingAction<?> delete, String collectionRole);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deleting orphans for collection '%s'")
	void deletingCollectionOrphans(String role);

	@LogMessage(level = TRACE)
	@Message(id = 530002, value = "Deleting orphaned child entity instance of type '%s'")
	void deletingCollectionOrphan(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Done deleting orphans for collection '%s'")
	void collectionOrphanDeletionCompleted(String role);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Finished processing cascade %s for entity '%s'")
	void entityCascadeCompleted(CascadingAction<?> action, String entityName);
}
