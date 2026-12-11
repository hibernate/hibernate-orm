package org.hibernate.orm.test.bytecode.enhance.collision.base;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/// Shares its simple name with a subclass in another package.
///
/// @author Steve Ebersole
@MappedSuperclass
@Access(AccessType.PROPERTY)
public class Item {
	private Integer id;
	private String name;

	@Id
	public Integer getId() {
		return id;
	}

	public void setId(Integer id) {
		this.id = id;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}
}
