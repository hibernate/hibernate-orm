package org.hibernate.processor.test.data.hhh21293;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
public class Book {
	@Id
	String isbn;

	@JdbcTypeCode(SqlTypes.JSON)
	List<String> tags;

	@JdbcTypeCode(SqlTypes.JSON)
	Map<String, Integer> ratings;

	UUID code;
}
