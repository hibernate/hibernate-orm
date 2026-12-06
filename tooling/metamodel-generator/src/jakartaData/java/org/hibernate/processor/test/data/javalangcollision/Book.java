package org.hibernate.processor.test.data.javalangcollision;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.NamedQuery;
import org.hibernate.annotations.NaturalId;

@Entity
@NamedQuery(name = "#titlesAndPages", query = "select title, pages from Book")
public class Book {
	@Id
	java.lang.String isbn;
	@NaturalId
	java.lang.String title;
	@NaturalId
	java.lang.String author;
	int pages;
}
