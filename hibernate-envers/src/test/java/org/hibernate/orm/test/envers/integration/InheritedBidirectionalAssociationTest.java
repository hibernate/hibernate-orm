package org.hibernate.orm.test.envers.integration;

import java.util.HashSet;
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
		InheritedBidirectionalAssociationTest.DescendantData.class,
		InheritedBidirectionalAssociationTest.OtherData.class,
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
			final var revisions = reader.getRevisions( MainUnit.class, 1L );
			assertEquals( 2, revisions.size() );
			assertEquals( 1, reader.find( MainUnit.class, 1L, revisions.get( 1 ) ).data.size() );
		} );
		scope.inTransaction( entityManager -> {
			final DescendantData data = new DescendantData();
			data.id = 3L;
			data.unit = entityManager.getReference( MainUnit.class, 1L );
			entityManager.persist( data );
		} );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var revisions = reader.getRevisions( MainUnit.class, 1L );
			assertEquals( 3, revisions.size() );
			assertEquals( 2, reader.find( MainUnit.class, 1L, revisions.get( 2 ) ).data.size() );
		} );
		scope.inTransaction( entityManager -> {
			final OtherData data = new OtherData();
			data.id = 6L;
			data.unit = entityManager.getReference( MainUnit.class, 1L );
			entityManager.persist( data );
		} );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var revisions = reader.getRevisions( MainUnit.class, 1L );
			assertEquals( 3, revisions.size() );
			assertEquals( 1, reader.getRevisions( OtherData.class, 6L ).size() );
			assertEquals( 2, reader.find( MainUnit.class, 1L, revisions.get( 2 ) ).data.size() );
		} );
		scope.inTransaction( entityManager -> entityManager.remove( entityManager.find( DescendantData.class, 3L ) ) );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var revisions = reader.getRevisions( MainUnit.class, 1L );
			assertEquals( 4, revisions.size() );
			assertEquals( 1, reader.find( MainUnit.class, 1L, revisions.get( 3 ) ).data.size() );
		} );
	}

	@Test
	void siblingDoesNotUpdateInverseRevision(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final MainUnit unit = new MainUnit();
			unit.id = 4L;
			entityManager.persist( unit );
		} );
		scope.inTransaction( entityManager -> {
			final OtherData data = new OtherData();
			data.id = 5L;
			data.unit = entityManager.find( MainUnit.class, 4L );
			entityManager.persist( data );
		} );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var revisions = reader.getRevisions( MainUnit.class, 4L );
			assertEquals( 1, revisions.size() );
			assertEquals( 1, reader.getRevisions( OtherData.class, 5L ).size() );
			assertEquals( 0, reader.find( MainUnit.class, 4L, revisions.get( 0 ) ).data.size() );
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

	@Entity(name = "DescendantData_HHH15006")
	@Audited
	public static class DescendantData extends MainData {
	}

	@Entity(name = "OtherData_HHH15006")
	@Audited
	public static class OtherData extends Data {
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
