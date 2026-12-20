package org.hibernate.orm.test.metamodel.representation.resolver.mixed;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

/** Declares its own resolver; the package and the document root declare others. */
@Entity(name = "MixedClassEntity")
@ManagedTypeRepresentationResolver(RecordingResolver.Closer.class)
public class MixedClassEntity {
	@Id
	Integer id;
}
