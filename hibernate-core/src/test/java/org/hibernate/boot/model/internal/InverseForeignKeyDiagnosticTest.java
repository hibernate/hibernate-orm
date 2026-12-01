package org.hibernate.boot.model.internal;

import org.hibernate.AnnotationException;
import org.hibernate.MappingException;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.mapping.RootClass;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@JiraKey("HHH-16527")
class InverseForeignKeyDiagnosticTest {
	@Test
	void missingInversePropertyIdentifiesAssociation() {
		final var context = mock( MetadataBuildingContext.class );
		final var target = new RootClass( context );
		target.setEntityName( "Book" );
		final var binder = new BagBinder( null, context );
		binder.propertyHolder = mock( PropertyHolder.class );
		when( binder.propertyHolder.getEntityName() ).thenReturn( "Author" );
		binder.propertyName = "books";
		final var joinColumns = new AnnotatedJoinColumns();
		joinColumns.setMappedBy( "authors" );

		final var exception = assertThrows( AnnotationException.class,
				() -> binder.bindManyToManyInverseForeignKey( target, joinColumns, null, false ) );
		assertThat( exception ).hasMessage( "Collection 'Author.books' is 'mappedBy' a property named 'authors'"
				+ " which does not exist in the target entity 'Book'" );
		assertThat( exception.getCause() ).isInstanceOf( MappingException.class );
	}
}
