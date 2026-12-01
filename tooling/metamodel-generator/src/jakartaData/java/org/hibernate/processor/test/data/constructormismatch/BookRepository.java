package org.hibernate.processor.test.data.constructormismatch;

import java.util.List;

import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;

@Repository
public interface BookRepository {
	@Query("select title, count(*) from Book group by title")
	List<BookSummary> summaries();
}
