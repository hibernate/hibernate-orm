package org.hibernate.processor.test.duplicateattribute;

import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/// @author Steve Ebersole
@MappedSuperclass
public class PropertyBase {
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
