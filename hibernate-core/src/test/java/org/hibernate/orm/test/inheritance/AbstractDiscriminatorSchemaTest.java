package org.hibernate.orm.test.inheritance;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.Table;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.InheritanceType.JOINED;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		AbstractDiscriminatorSchemaTest.AbstractJoinedEntity.class,
		AbstractDiscriminatorSchemaTest.AbstractSingleTableEntity.class
})
@SessionFactory
class AbstractDiscriminatorSchemaTest {
	@ParameterizedTest
	@ValueSource(classes = { AbstractJoinedEntity.class, AbstractSingleTableEntity.class })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20293")
	void abstractRootWithoutSubclasses(Class<?> entityClass, SessionFactoryScope scope) {
		var binding = scope.getMetadataImplementor().getEntityBinding( entityClass.getName() );
		var discriminator = binding.getDiscriminator().getColumns().get( 0 );
		assertThat( discriminator.getCheckConstraints() ).isEmpty();
		scope.inSession( session -> assertThat( session.createNativeQuery(
				"select count(*) from " + binding.getTable().getName(),
				Long.class
		).getSingleResult() ).isZero() );
	}

	@Entity(name = "AbstractJoinedEntity")
	@Table(name = "abstract_joined_entity")
	@Inheritance(strategy = JOINED)
	@DiscriminatorColumn(name = "entity_kind")
	static abstract class AbstractJoinedEntity {
		@Id
		Long id;
	}

	@Entity(name = "AbstractSingleTableEntity")
	@Table(name = "abstract_single_entity")
	@Inheritance(strategy = SINGLE_TABLE)
	@DiscriminatorColumn(name = "entity_kind")
	static abstract class AbstractSingleTableEntity {
		@Id
		Long id;
	}
}
