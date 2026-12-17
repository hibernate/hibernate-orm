package org.hibernate.processor.test.embeddable.mappedby;

import java.util.List;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

public class ValidMapping {
	@Entity
	public static class Primary {
		@Id
		int id;
		@Embedded
		Component component;
	}

	@Embeddable
	public static class Component {
		@OneToMany(mappedBy = "primary")
		List<Secondary> secondaries;
	}

	@Entity
	public static class Secondary {
		@Id
		int id;
		@ManyToOne
		Primary primary;
	}
}
