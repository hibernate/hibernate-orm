package org.hibernate.orm.test.mapping.duplicate.other;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/// A mapped superclass whose `name` accessors are package-private, and so
/// cannot be overridden by a subclass in another package.
///
/// @author Steve Ebersole
@MappedSuperclass
@Access(AccessType.PROPERTY)
public class PackagePrivateAccessorBase {
	private Integer id;
	private String name;

	@Id
	public Integer getId() {
		return id;
	}

	public void setId(Integer id) {
		this.id = id;
	}

	String getName() {
		return name;
	}

	void setName(String name) {
		this.name = name;
	}
}
