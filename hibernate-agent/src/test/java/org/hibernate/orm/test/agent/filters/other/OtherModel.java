package org.hibernate.orm.test.agent.filters.other;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/// A model whose package decides whether the Java agent enhances it.
///
/// @author Steve Ebersole
public class OtherModel {

	@Entity(name = "Other")
	public static class Other {
		@Id
		private Long id;
		private String name;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}
}
