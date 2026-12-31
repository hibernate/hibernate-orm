package org.hibernate.orm.test.metamodel.representation.resolver.scoped;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity(name = "PackageEntity")
public class PackageEntity {
	@Id
	Integer id;
}
