package org.hibernate.processor.test.data.javalangcollision;

import jakarta.data.Sort;
import jakarta.data.page.CursoredPage;
import jakarta.data.page.PageRequest;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Insert;
import jakarta.data.repository.OrderBy;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;

import java.util.List;

@Repository
public interface Library {

	@Find
	Book book(java.lang.String isbn);

	@Find
	Book book(java.lang.String title, java.lang.String author);

	@Find
	List<Book> books(@By("isbn") java.lang.String[] isbns);

	@Find
	@OrderBy("title")
	CursoredPage<Book> books(PageRequest pageRequest);

	@Query("where title like :title")
	List<Book> booksByTitle(java.lang.String title, Sort<? super Book>... order);

	@Insert
	void insert(Book book);
}
