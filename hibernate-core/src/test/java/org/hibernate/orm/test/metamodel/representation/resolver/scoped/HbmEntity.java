package org.hibernate.orm.test.metamodel.representation.resolver.scoped;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

/**
 * Mapped only in {@code hbm.xml}.
 */
@ManagedTypeRepresentationResolver(RecordingResolver.Closer.class)
public class HbmEntity {
	Integer id;
	HbmPart part;
}
