package org.hibernate.orm.test.bytecode.enhancement.basic;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.hibernate.AnnotationException;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;

/**
 * An entity which declares a field with the name of a persistent field of its
 * mapped superclass has two persistent attributes with that name, and is rejected.
 * <p>
 * Before 9.0 the field of the entity silently replaced the one of the mapped
 * superclass, with and without bytecode enhancement.
 */
@JiraKey("HHH-15505")
@ServiceRegistry
public class OverriddenFieldTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	public void test(ServiceRegistryScope scope) {
		final var sources = new MappingSources()
				.addManagedClass( AbstractEntity.class )
				.addManagedClass( Fruit.class );
		final var exception = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources )
		);
		final String message = exception.getMessage();
		assertTrue( message.contains( "named 'name'" ), message );
		assertTrue( message.contains( AbstractEntity.class.getName() + ".name" ), message );
		assertTrue( message.contains( Fruit.class.getName() + ".name" ), message );
	}

	@MappedSuperclass
	public static class AbstractEntity {

		@Column(length = 40, unique = true)
		private String name;

	}

	@Entity
	@Table(name = "known_fruits")
	public static class Fruit extends AbstractEntity {

		@Id
		private Integer id;

		@Column(length = 40, unique = true)
		private String name;

		public Fruit() {
		}

		public Fruit(String name) {
			this.name = name;
		}

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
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
