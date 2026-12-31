package org.hibernate.orm.test.metamodel.representation.resolver.mixed;

import jakarta.persistence.Embeddable;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

@Embeddable
@ManagedTypeRepresentationResolver(RecordingResolver.Closer.class)
public class MixedClassEmbeddable {
	String classValue;
}
