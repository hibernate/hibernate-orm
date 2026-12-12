package org.hibernate.boot.model.internal;

import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;

import org.hibernate.AnnotationException;
import org.hibernate.MappingException;
import org.hibernate.annotations.processing.Exclude;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@JiraKey("HHH-16527")
@ServiceRegistry
@Exclude
class InverseForeignKeyDiagnosticTest {
	@Test
	void missingInversePropertyIdentifiesAssociation(ServiceRegistryScope scope) {
		final var exception = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), Author.class, Book.class )
		);
		assertThat( exception ).hasMessage( "Collection '" + Author.class.getName() + ".books'"
				+ " is 'mappedBy' a property named 'authors'"
				+ " which does not exist in the target entity '" + Book.class.getName() + "'" );
		assertThat( exception.getCause() ).isInstanceOf( MappingException.class );
	}

	@Test
	void missingInverseOneToManyPropertyIdentifiesAssociation(ServiceRegistryScope scope) {
		final var exception = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), Publisher.class, Book.class )
		);
		assertThat( exception ).hasMessage( "Collection '" + Publisher.class.getName() + ".books'"
				+ " is 'mappedBy' a property named 'publisher'"
				+ " which does not exist in the target entity '" + Book.class.getName() + "'" );
		assertThat( exception.getCause() ).isInstanceOf( MappingException.class );
	}

	@Entity(name = "Author")
	static class Author {
		@Id
		Long id;

		@ManyToMany(mappedBy = "authors")
		List<Book> books;
	}

	@Entity(name = "Publisher")
	static class Publisher {
		@Id
		Long id;

		@OneToMany(mappedBy = "publisher")
		List<Book> books;
	}

	@Entity(name = "Book")
	static class Book {
		@Id
		Long id;
	}
}
