package org.hibernate.annotations;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Specifies that SQL {@code insert} statements for the annotated entity
 * are generated dynamically, and only include the columns to which a
 * non-null value must be assigned.
 * <p>
 * This might result in improved performance if an entity is likely to
 * have many null attributes when it is first made persistent. However,
 * there is a cost associated with generating the SQL at runtime.
 * <p>
 * This annotation may be combined with {@link ColumnDefault @ColumnDefault}
 * and {@link Generated @Generated} to let the database supply a default
 * value when an entity attribute is null, while still allowing an explicit
 * value to be assigned by the application program:
 * <pre>
 * &#064;Entity
 * &#064;DynamicInsert
 * class Thing {
 *     &#064;Id
 *     Long id;
 *
 *     &#064;Column(nullable = false)
 *     &#064;ColumnDefault("true")
 *     &#064;Generated(writable = true)
 *     Boolean enabled;
 * }
 * </pre>
 * If {@code enabled} is null when the entity is made persistent, its
 * column is omitted from the SQL {@code insert} statement and the
 * database assigns the specified default value of {@code true}.
 *
 * @author Steve Ebersole
 *
 * @see ColumnDefault
 * @see Generated
 */
@Target( TYPE )
@Retention( RUNTIME )
public @interface DynamicInsert {
}
