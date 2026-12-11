package org.hibernate.orm.test.mapping.naturalid.inheritance;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;

import org.hibernate.AnnotationException;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.annotations.NaturalId;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An accessor which overrides a persistent property of a mapped superclass
 * inherits its mapping, and so may not be annotated {@code @NaturalId}.
 */
@ServiceRegistry
public class MappedSuperclassOverrideTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	public void testModel(ServiceRegistryScope scope) {
		final var sources = new MappingSources()
				.addManagedClass( MyMappedSuperclass.class )
				.addManagedClass( MyEntity.class );
		final var exception = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources )
		);
		assertTrue( exception.getMessage().contains( "'@NaturalId'" ), exception.getMessage() );
		assertTrue( exception.getMessage().contains( MyEntity.class.getName() + ".getName" ), exception.getMessage() );
	}

	@MappedSuperclass
	public abstract static class MyMappedSuperclass {
		private Integer id;
		private String name;

		public MyMappedSuperclass() {
		}

		public MyMappedSuperclass(Integer id, String name) {
			this.id = id;
			this.name = name;
		}

		@Id
		public Integer getId() {
			return id;
		}

		protected void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity( name = "MyEntity" )
	@Table( name = "the_entity" )
	public static class MyEntity extends MyMappedSuperclass {
		public MyEntity() {
			super();
		}

		public MyEntity(Integer id, String name) {
			super( id, name );
		}

		@Override
		@NaturalId
		public String getName() {
			return super.getName();
		}
	}
}
