package org.hibernate.orm.test.metamodel.representation.resolver.scoped;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

/**
 * Mapped as a {@code <component/>} whose class is inferred from {@link HbmEntity#part}.
 */
@ManagedTypeRepresentationResolver(RecordingResolver.Closer.class)
public class HbmPart {
	String label;
}
