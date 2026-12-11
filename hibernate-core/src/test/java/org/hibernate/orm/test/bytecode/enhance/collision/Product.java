package org.hibernate.orm.test.bytecode.enhance.collision;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Entity;
import org.hibernate.orm.test.bytecode.enhance.collision.base.Item;

/// As [org.hibernate.orm.test.bytecode.enhance.collision.Item], but with a
/// simple name of its own.
///
/// @author Steve Ebersole
@Entity(name = "CollidingProduct")
@Access(AccessType.PROPERTY)
public class Product extends Item {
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
