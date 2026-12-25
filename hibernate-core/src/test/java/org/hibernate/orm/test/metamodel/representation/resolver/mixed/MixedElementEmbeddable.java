package org.hibernate.orm.test.metamodel.representation.resolver.mixed;

import jakarta.persistence.Embeddable;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

/** Annotated, but its {@code <embeddable>} element declares another resolver. */
@Embeddable
@ManagedTypeRepresentationResolver(RecordingResolver.class)
public class MixedElementEmbeddable {
	String elementValue;
}
