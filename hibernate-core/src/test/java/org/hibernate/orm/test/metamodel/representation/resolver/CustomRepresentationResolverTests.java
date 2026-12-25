package org.hibernate.orm.test.metamodel.representation.resolver;

import jakarta.persistence.metamodel.SingularAttribute;

import org.hibernate.query.QueryTypeMismatchException;
import org.hibernate.orm.test.metamodel.representation.resolver.custom.Document;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.instanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A resolver whose strategies represent class-less types as {@link Document}s, not maps: the
 * representation reaches the JPA metamodel, so typed entity and embeddable queries accept it and still
 * reject incompatible result types.
 */
@JiraKey("HHH-20967")
@DomainModel(xmlMappings = "org/hibernate/orm/test/metamodel/representation/resolver/custom.orm.xml")
@SessionFactory
public class CustomRepresentationResolverTests {
	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery( "delete CustomEntity" ).executeUpdate() );
	}

	@Test
	public void jpaMetamodelReportsTheCustomRepresentation(SessionFactoryScope scope) {
		final var entity = scope.getSessionFactory().getJpaMetamodel().entity( "CustomEntity" );
		assertThat( entity.getJavaType(), equalTo( Document.class ) );
		final var address = (SingularAttribute<?, ?>) entity.getAttribute( "address" );
		assertThat( address.getType().getJavaType(), equalTo( Document.class ) );
	}

	@Test
	public void typedEntityQueryReturnsTheCustomRepresentation(SessionFactoryScope scope) {
		persistOne( scope );
		scope.inTransaction( session -> {
			final var loaded = session.createQuery( "from CustomEntity", Document.class ).getSingleResult();
			assertThat( loaded.getType(), equalTo( "CustomEntity" ) );
			assertThat( loaded.get( "id" ), equalTo( 1 ) );
			assertThat( loaded.get( "name" ), equalTo( "first" ) );
			assertThat( loaded.get( "address" ), instanceOf( Document.class ) );
			final var address = (Document) loaded.get( "address" );
			assertThat( address.getType(), equalTo( "CustomAddress" ) );
			assertThat( address.get( "street" ), equalTo( "Main Street" ) );
			assertThat( address.get( "city" ), equalTo( "Springfield" ) );
		} );
	}

	@Test
	public void typedEmbeddableProjectionReturnsTheCustomRepresentation(SessionFactoryScope scope) {
		persistOne( scope );
		scope.inTransaction( session -> {
			final var address = session.createQuery( "select e.address from CustomEntity e", Document.class )
					.getSingleResult();
			assertThat( address.getType(), equalTo( "CustomAddress" ) );
			assertThat( address.get( "street" ), equalTo( "Main Street" ) );
			assertThat( address.get( "city" ), equalTo( "Springfield" ) );
		} );
	}

	@Test
	public void incompatibleResultTypesAreStillRejected(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThrows( QueryTypeMismatchException.class,
					() -> session.createQuery( "from CustomEntity", String.class ).getResultList() );
			assertThrows( QueryTypeMismatchException.class,
					() -> session.createQuery( "select e.address from CustomEntity e", Integer.class ).getResultList() );
		} );
	}

	private static void persistOne(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var address = new Document( "CustomAddress" )
					.set( "street", "Main Street" )
					.set( "city", "Springfield" );
			final var entity = new Document( "CustomEntity" )
					.set( "id", 1 )
					.set( "name", "first" )
					.set( "address", address );
			session.persist( entity );
		} );
	}
}
