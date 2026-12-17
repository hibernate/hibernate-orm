package org.hibernate.processor.test.embeddable.mappedby;

import java.util.List;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;

public class InvalidMapping {
	@Entity
	public static class Primary {
		@Id
		int id;
		@Embedded
		Component component;
	}

	@Embeddable
	public static class Component {
		@OneToMany(mappedBy = "missing")
		List<Secondary> missingMember;
		@OneToMany(mappedBy = "primary")
		List<Secondary> wrongAssociation;
	}

	@Entity
	public static class Secondary {
		@Id
		int id;
		@OneToOne
		Primary primary;
	}
}
