package org.hibernate.processor.test.duplicateattribute;

import jakarta.persistence.Entity;

/// Overrides the accessors of an inherited persistent property, with a backing
/// field of its own.
///
/// @author Steve Ebersole
@Entity
public class BackedPropertyEntity extends PropertyBase {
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
