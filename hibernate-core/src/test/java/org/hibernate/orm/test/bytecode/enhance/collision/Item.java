package org.hibernate.orm.test.bytecode.enhance.collision;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Entity;

/// Has the simple name of its superclass, and a field with the name and type
/// of one of the fields of that superclass.
///
/// @author Steve Ebersole
@Entity(name = "CollidingItem")
@Access(AccessType.PROPERTY)
public class Item extends org.hibernate.orm.test.bytecode.enhance.collision.base.Item {
	private String name;

	@Override
	public String getName() {
		return name;
	}

	@Override
	public void setName(String name) {
		this.name = name;
	}
}
