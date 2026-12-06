package org.hibernate.metamodel.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.RepresentationMode;
import org.hibernate.accessor.MultiValueReader;
import org.hibernate.accessor.MultiValueWriter;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * Defines a singular extension point for capabilities pertaining to
 * a representation mode.  Acts as a factory for delegates encapsulating
 * these capabilities.
 *
 * @see org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver
 */
@Incubating(since = "5.4")
public interface ManagedTypeRepresentationStrategy {
	/**
	 * The mode represented
	 */
	@Nonnull
	RepresentationMode getMode();

	/**
	 * The multi-value reader for bulk property access, or null if not available.
	 */
	@Nullable MultiValueReader getMultiValueReader();

	/**
	 * The multi-value writer for bulk property access, or null if not available.
	 */
	@Nullable MultiValueWriter getMultiValueWriter();

	/**
	 * A bulk writer that skips collection property setters which may be deferred.
	 * The values retain the same positions as in the full writer's input array.
	 * Returns null if this representation does not support such a writer.
	 */
	default @Nullable MultiValueWriter getCollectionSkippingWriter() {
		return null;
	}

	/**
	 * The Java type descriptor for the concrete type.  For dynamic-map models
	 * this will return the JTD for java.util.Map
	 */
	@Nonnull
	JavaType<?> getMappedJavaType();

	/**
	 * Create the property accessor object for the specified attribute
	 */
	@Nullable
	PropertyAccess resolvePropertyAccess(@Nonnull Property bootAttributeDescriptor);
}
