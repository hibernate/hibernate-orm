package org.hibernate.orm.test.metamodel.representation.resolver.mixed.plain;

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** Neither it nor its package declares a resolver; only the document root does. */
@Entity(name = "MixedRootEntity")
public class MixedRootEntity {
	@Id
	Integer id;
	@Embedded
	MixedRootEmbeddable rootPart;
}
