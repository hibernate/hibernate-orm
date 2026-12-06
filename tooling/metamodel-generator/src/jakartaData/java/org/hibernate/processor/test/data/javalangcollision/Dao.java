package org.hibernate.processor.test.data.javalangcollision;

import jakarta.persistence.EntityManager;
import org.hibernate.annotations.processing.Find;
import org.hibernate.annotations.processing.HQL;
import org.hibernate.query.Order;

import java.util.List;

public interface Dao {

	EntityManager getEntityManager();

	@Find
	Book book(java.lang.String isbn);

	@Find
	Book book(java.lang.String title, java.lang.String author);

	@Find
	List<Book> books(java.lang.String[] isbn);

	@HQL("where title like ?1")
	List<Book> booksByTitle(java.lang.String title, Order<? super Book>... order);
}
