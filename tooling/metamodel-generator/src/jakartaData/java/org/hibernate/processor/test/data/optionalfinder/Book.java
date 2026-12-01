package org.hibernate.processor.test.data.optionalfinder;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

@Entity
public class Book {
	@Id
	String isbn;
	String title;
	@ManyToOne
	Publisher publisher;

	@Entity
	public static class Publisher {
		@Id
		int id;
		String name;
	}
}
