package org.hibernate.envers;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an entity to be created whenever a new revision is generated. The revision entity must have a
 * unique property, preferably its primary identifier, annotated with {@link RevisionNumber} and of type
 * {@code int}, {@link Integer}, {@code long}, or {@link Long}. It must also have a property annotated
 * with {@link RevisionTimestamp} and of type {@code long}, {@link Long}, {@link java.util.Date},
 * {@link java.sql.Date java.sql.Date}, {@link java.time.LocalDateTime}, or {@link java.time.Instant}.
 * <p>
 * {@link DefaultRevisionEntity} already declares these properties, so you may extend it or define your
 * own revision entity from scratch.
 *
 * @author Adam Warski (adam at warski dot org)
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface RevisionEntity {
	/**
	 * The optional listener that will be used to fill in the custom revision entity.
	 * May also be specified using the {@code org.hibernate.envers.revision_listener} configuration property.
	 */
	Class<? extends RevisionListener> value() default RevisionListener.class;
}
