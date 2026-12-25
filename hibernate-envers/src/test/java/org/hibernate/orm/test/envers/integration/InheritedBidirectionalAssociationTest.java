package org.hibernate.orm.test.envers.integration;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;

import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.Audited;

import org.hibernate.testing.envers.junit.EnversTest;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnversTest
@Jpa(annotatedClasses = {
		InheritedBidirectionalAssociationTest.Data.class,
		InheritedBidirectionalAssociationTest.MainData.class,
		InheritedBidirectionalAssociationTest.MainUnit.class
})
class InheritedBidirectionalAssociationTest {
	@Test
	void inheritedOwningAssociationUpdatesInverseRevision(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final MainUnit unit = new MainUnit();
			unit.id = 1L;
			entityManager.persist( unit );
		} );
		scope.inTransaction( entityManager -> {
			final MainData data = new MainData();
			data.id = 2L;
			data.unit = entityManager.find( MainUnit.class, 1L );
			entityManager.persist( data );
		} );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			assertEquals( List.of( 1, 2 ), reader.getRevisions( MainUnit.class, 1L ) );
			assertEquals( 1, reader.find( MainUnit.class, 1L, 2 ).data.size() );
		} );
	}

	@Entity(name = "Data_HHH15006")
	@Audited
	public abstract static class Data {
		@Id
		Long id;

		@ManyToOne
		@JoinColumn(name = "unit_id", updatable = false, nullable = false)
		MainUnit unit;
	}

	@Entity(name = "MainData_HHH15006")
	@Audited
	public static class MainData extends Data {
	}

	@MappedSuperclass
	public abstract static class Unit {
		@Id
		Long id;
	}

	@Entity(name = "MainUnit_HHH15006")
	@Audited
	public static class MainUnit extends Unit {
		@OneToMany(mappedBy = "unit")
		Set<MainData> data = new HashSet<>();
	}
}
