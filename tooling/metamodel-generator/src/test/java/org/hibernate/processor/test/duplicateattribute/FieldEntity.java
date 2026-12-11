package org.hibernate.processor.test.duplicateattribute;

import jakarta.persistence.Entity;

/// Declares a second persistent field named `name`.
///
/// @author Steve Ebersole
@Entity
public class FieldEntity extends FieldBase {
	String name;
}
