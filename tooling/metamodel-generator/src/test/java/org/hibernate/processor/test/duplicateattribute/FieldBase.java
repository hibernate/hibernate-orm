package org.hibernate.processor.test.duplicateattribute;

import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/// @author Steve Ebersole
@MappedSuperclass
public class FieldBase {
	@Id
	Integer id;
	String name;
}
