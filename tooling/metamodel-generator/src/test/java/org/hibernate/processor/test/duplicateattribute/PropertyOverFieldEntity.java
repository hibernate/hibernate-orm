package org.hibernate.processor.test.duplicateattribute;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Entity;

/// Declares a persistent property with the name of an inherited persistent field.
///
/// @author Steve Ebersole
@Entity
@Access(AccessType.PROPERTY)
public class PropertyOverFieldEntity extends FieldBase {
	private String other;

	public String getName() {
		return other;
	}

	public void setName(String name) {
		this.other = name;
	}
}
