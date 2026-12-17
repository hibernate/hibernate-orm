package org.hibernate.processor.test.data.hhh21293;

import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.processor.test.data.hhh21293.other.Class;
import org.hibernate.processor.test.data.hhh21293.other.SuppressWarnings;
import org.hibernate.type.SqlTypes;

@Entity
public class ClassifiedBook {
	@Id
	String isbn;

	Class category;

	SuppressWarnings warnings;

	@JdbcTypeCode(SqlTypes.JSON)
	List<String> tags;
}
