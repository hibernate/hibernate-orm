package org.hibernate.processor.test.data.innerclass;

import java.util.List;

import jakarta.data.repository.Find;
import jakarta.data.repository.OrderBy;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class OrderedBook {
	@Id
	public Long id;

	public String title;

	@Repository
	public interface Repo {
		@Find
		@OrderBy(OrderedBook_.TITLE)
		List<OrderedBook> all();

		@Find
		@Select(OrderedBook_.TITLE)
		@OrderBy(OrderedBook_.TITLE)
		List<String> titles();
	}
}
