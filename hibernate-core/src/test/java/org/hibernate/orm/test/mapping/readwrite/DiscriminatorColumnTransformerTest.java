package org.hibernate.orm.test.mapping.readwrite;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.Table;

import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelProducer;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel
@SessionFactory
class DiscriminatorColumnTransformerTest implements DomainModelProducer {
	@Override
	public MetadataImplementor produceModel(StandardServiceRegistry registry) {
		final var model = (MetadataImplementor) MetadataBuildingHelper.buildMetadata( registry, new MappingSources()
				.addManagedClass( Parent.class )
				.addManagedClass( Child.class ) );
		final var column = model.getEntityBinding( Parent.class.getName() ).getDiscriminator().getColumns().get( 0 );
		// Swap the two values so that both still satisfy the discriminator check constraint.
		column.setCustomRead( "3 - dtype" );
		column.setCustomWrite( "3 - ?" );
		return model;
	}

	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Parent();
			parent.id = 1L;
			session.persist( parent );
			final var child = new Child();
			child.id = 2L;
			child.details = "child";
			session.persist( child );
		} );
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void discriminatorReadAndWrite(SessionFactoryScope scope) {
		scope.inSession( session -> {
			assertThat( session.createNativeQuery(
					"select dtype from transformed_parent where id = 2",
					Integer.class
			).getSingleResult() ).isEqualTo( 1 );
			assertThat( session.find( Parent.class, 2L ) ).isInstanceOf( Child.class );
		} );
		scope.inSession( session -> assertThat( session.find( Child.class, 2L ) ).isNotNull() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void treatUsesTransformedDiscriminator(SessionFactoryScope scope) {
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select treat(p as Child).details from Parent p",
				String.class
		).getResultList() ).containsExactly( "child" ) );
	}

	@Entity(name = "Parent")
	@Inheritance
	@Table(name = "transformed_parent")
	@DiscriminatorColumn(name = "dtype", discriminatorType = DiscriminatorType.INTEGER)
	@DiscriminatorValue("1")
	static class Parent {
		@Id
		Long id;
	}

	@Entity(name = "Child")
	@DiscriminatorValue("2")
	static class Child extends Parent {
		String details;
	}
}
