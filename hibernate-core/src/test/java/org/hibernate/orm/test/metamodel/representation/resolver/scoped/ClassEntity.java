package org.hibernate.orm.test.metamodel.representation.resolver.scoped;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

@Entity(name = "ClassEntity")
@ManagedTypeRepresentationResolver(RecordingResolver.Closer.class)
public class ClassEntity {
	@Id
	Integer id;
}
