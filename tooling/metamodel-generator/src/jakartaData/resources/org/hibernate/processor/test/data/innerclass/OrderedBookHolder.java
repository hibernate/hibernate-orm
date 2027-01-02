package org.hibernate.processor.test.data.innerclass;

import java.util.List;

import jakarta.data.repository.Find;
import jakarta.data.repository.OrderBy;
import jakarta.data.repository.Repository;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

public class OrderedBookHolder {
	@Entity
	public static class Novel {
		@Id
		public Long id;

		public String title;

		@Repository
		public interface Repo {
			@Find
			@OrderBy(OrderedBookHolder_.Novel_.TITLE)
			List<Novel> all();
		}
	}
}
