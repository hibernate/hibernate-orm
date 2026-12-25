package org.hibernate.orm.test.annotations.derivedidentities;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@JiraKey("HHH-7135")
@DomainModel(annotatedClasses = {
		SharedTableDerivedIdentityTest.SharedOwner.class,
		SharedTableDerivedIdentityTest.SameTableDependent.class,
		SharedTableDerivedIdentityTest.ExternalOwner.class,
		SharedTableDerivedIdentityTest.ExternalDependent.class
})
class SharedTableDerivedIdentityTest {
	@Test
	void bootSharedTableMappings(DomainModelScope scope) {
		assertNotNull( scope.getDomainModel().getEntityBinding( SameTableDependent.class.getName() ) );
		assertNotNull( scope.getDomainModel().getEntityBinding( ExternalDependent.class.getName() ) );
	}

	@Entity(name = "SharedDerivedOwner")
	@Table(name = "shared_derived")
	public static class SharedOwner {
		@Id
		Integer id;
	}

	@Entity(name = "SameTableDependent")
	@Table(name = "shared_derived")
	public static class SameTableDependent {
		@Id
		@OneToOne
		@JoinColumn(name = "id")
		SharedOwner owner;
	}

	@Entity(name = "ExternalDerivedOwner")
	public static class ExternalOwner {
		@Id
		Integer id;
	}

	@Entity(name = "ExternalDependent")
	@Table(name = "shared_derived")
	public static class ExternalDependent {
		@Id
		@ManyToOne
		@JoinColumn(name = "id")
		ExternalOwner owner;
	}
}
