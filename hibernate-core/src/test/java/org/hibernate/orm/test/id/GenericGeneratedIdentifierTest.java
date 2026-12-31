package org.hibernate.orm.test.id;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.cfg.JpaComplianceSettings;

import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Jpa(annotatedClasses = {
		GenericGeneratedIdentifierTest.UuidEntity.class,
		GenericGeneratedIdentifierTest.UuidDescendant.class,
		GenericGeneratedIdentifierTest.NumericEntity.class,
		GenericGeneratedIdentifierTest.ExplicitUuidEntity.class
}, integrationSettings = @Setting(name = JpaComplianceSettings.JPA_ID_GENERATOR_GLOBAL_SCOPE_COMPLIANCE, value = "false"))
class GenericGeneratedIdentifierTest {
	@Test
	void concreteIdentifierTypes(EntityManagerFactoryScope scope) {
		final var metamodel = scope.getEntityManagerFactory().getMetamodel();
		assertEquals( UUID.class, metamodel.entity( UuidEntity.class ).getIdType().getJavaType() );
		assertEquals( Long.class, metamodel.entity( NumericEntity.class ).getIdType().getJavaType() );
		assertEquals( UUID.class, metamodel.entity( UuidDescendant.class ).getIdType().getJavaType() );
		assertEquals( UUID.class, metamodel.entity( UuidEntity.class ).getId( UUID.class ).getJavaType() );
		assertEquals( Long.class, metamodel.entity( NumericEntity.class ).getId( Long.class ).getJavaType() );
		assertThrows( IllegalArgumentException.class, () -> metamodel.entity( UuidEntity.class ).getDeclaredId( UUID.class ) );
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

	@Test
	void inheritedUuidIdentifierPath(EntityManagerFactoryScope scope) {
		final UuidDescendant entity = new UuidDescendant();
		scope.inTransaction( entityManager -> entityManager.persist( entity ) );
		assertNotNull( entity.id );
		scope.inTransaction( entityManager -> {
			final var builder = entityManager.getCriteriaBuilder();
			final var query = builder.createQuery( UUID.class );
			final var root = query.from( UuidDescendant.class );
			query.select( root.<UUID>get( "id" ) );
			assertEquals( entity.id, entityManager.createQuery( query ).getSingleResult() );
			assertEquals( entity.id, entityManager.createQuery(
					"select id(e) from GenericUuidDescendant e", UUID.class ).getSingleResult() );
		} );
	}

	@Test
	void explicitUuidGenerator(EntityManagerFactoryScope scope) {
		final ExplicitUuidEntity entity = new ExplicitUuidEntity();
		scope.inTransaction( entityManager -> entityManager.persist( entity ) );
		assertNotNull( entity.id );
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

	@Entity(name = "GenericUuidDescendant")
	public static class UuidDescendant extends UuidEntity {
	}

	@Entity(name = "ExplicitGeneratedUuidEntity")
	public static class ExplicitUuidEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.UUID)
		UUID id;
	}

	@Entity(name = "GenericNumericEntity")
	public static class NumericEntity extends GenericEntity<Long> {
	}
}
