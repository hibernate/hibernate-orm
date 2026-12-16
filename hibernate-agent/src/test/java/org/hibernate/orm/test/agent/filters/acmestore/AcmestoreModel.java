package org.hibernate.orm.test.agent.filters.acmestore;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/// A model whose package decides whether the Java agent enhances it.
///
/// @author Steve Ebersole
public class AcmestoreModel {

	@Entity(name = "Lookalike")
	public static class Lookalike {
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
