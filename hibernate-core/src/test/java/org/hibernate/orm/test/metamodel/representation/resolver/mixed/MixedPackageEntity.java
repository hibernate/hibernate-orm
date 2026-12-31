package org.hibernate.orm.test.metamodel.representation.resolver.mixed;

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** Declares nothing itself; its package and the document root do. */
@Entity(name = "MixedPackageEntity")
public class MixedPackageEntity {
	@Id
	Integer id;
	@Embedded
	MixedClassEmbeddable classPart;
	@Embedded
	MixedPackageEmbeddable packagePart;
	@Embedded
	MixedElementEmbeddable elementPart;
}
