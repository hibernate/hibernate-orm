package org.hibernate.query.hql.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Interpretation of HQL and JPQL queries.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 701000, max = 701999)
@ValidIdRange(min = 701001, max = 701099)
@SubSystemLogging(
		name = HqlLogging.NAME,
		description = "Interpretation of HQL and JPQL queries"
)
@Internal
public interface HqlLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".query.hql";

	HqlLogging HQL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			HqlLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "HQL: %s")
	void translatingHql(String query);

	@LogMessage(level = WARN)
	@Message(id = 701001, value = "Misuse of HQL elements() or indices() function, use element() or index() instead")
	void misuseOfElementsOrIndices();

	@LogMessage(level = DEBUG)
	@Message(
			id = 701002,
			value = "Raw selection of plural attribute not supported by JPA. Use 'value(%1$s)' or 'key(%1$s)' to indicate what part of the collection to select"
	)
	void rawPluralAttributeSelection(String alias);

	@LogMessage(level = DEBUG)
	@Message(id = 701003, value = "Questionable sorting by constant value: %s")
	void sortingByConstant(SqmExpression<?> expression);
}
