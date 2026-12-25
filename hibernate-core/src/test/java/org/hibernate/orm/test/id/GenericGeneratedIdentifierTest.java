package org.hibernate.orm.test.id;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@Jpa(annotatedClasses = { GenericGeneratedIdentifierTest.UuidEntity.class, GenericGeneratedIdentifierTest.NumericEntity.class })
class GenericGeneratedIdentifierTest {
	@Test
	void concreteIdentifierTypes(EntityManagerFactoryScope scope) {
		final var metamodel = scope.getEntityManagerFactory().getMetamodel();
		assertEquals( UUID.class, metamodel.entity( UuidEntity.class ).getIdType().getJavaType() );
		assertEquals( Long.class, metamodel.entity( NumericEntity.class ).getIdType().getJavaType() );
	}

	@Test
	void generatedUuid(EntityManagerFactoryScope scope) {
		final UuidEntity entity = new UuidEntity();
		scope.inTransaction( entityManager -> entityManager.persist( entity ) );
		assertNotNull( entity.id );
		scope.inTransaction( entityManager -> assertNotNull( entityManager.find( UuidEntity.class, entity.id ) ) );
	}

	@Test
	void generatedNumericId(EntityManagerFactoryScope scope) {
		final NumericEntity entity = new NumericEntity();
		scope.inTransaction( entityManager -> entityManager.persist( entity ) );
		assertNotNull( entity.id );
		scope.inTransaction( entityManager -> assertNotNull( entityManager.find( NumericEntity.class, entity.id ) ) );
	}

	@MappedSuperclass
	public abstract static class GenericEntity<PK extends Serializable> {
		@Id
		@GeneratedValue
		PK id;
	}

	@Entity(name = "GenericUuidEntity")
	public static class UuidEntity extends GenericEntity<UUID> {
	}

	@Entity(name = "GenericNumericEntity")
	public static class NumericEntity extends GenericEntity<Long> {
	}
}
