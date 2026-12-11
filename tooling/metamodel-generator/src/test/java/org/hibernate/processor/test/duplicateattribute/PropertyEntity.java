package org.hibernate.processor.test.duplicateattribute;

import jakarta.persistence.Entity;

/// Overrides the accessor of an inherited persistent property.
///
/// @author Steve Ebersole
@Entity
public class PropertyEntity extends PropertyBase {
	@Override
	public String getName() {
		return super.getName();
	}
}
