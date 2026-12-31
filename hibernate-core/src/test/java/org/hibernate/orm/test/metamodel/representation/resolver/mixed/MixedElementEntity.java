package org.hibernate.orm.test.metamodel.representation.resolver.mixed;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

/** Annotated, but its {@code <entity>} element declares another resolver. */
@Entity(name = "MixedElementEntity")
@ManagedTypeRepresentationResolver(RecordingResolver.class)
public class MixedElementEntity {
	@Id
	Integer id;
}
