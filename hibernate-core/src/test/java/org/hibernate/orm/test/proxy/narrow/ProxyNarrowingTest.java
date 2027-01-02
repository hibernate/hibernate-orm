package org.hibernate.orm.test.proxy.narrow;

import org.hibernate.Hibernate;
import org.hibernate.proxy.HibernateProxy;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;


/**
 * @author Yoann Rodière
 * @author Guillaume Smet
 */
@DomainModel(
		annotatedClasses = {
				AbstractEntity.class, ConcreteEntity.class, LazyAbstractEntityReference.class
		}
)
@SessionFactory
public class ProxyNarrowingTest {

	@Test
	public void testNarrowedProxyIsInitializedIfOriginalProxyIsInitialized(SessionFactoryScope scope) {

		Integer entityReferenceId = scope.fromTransaction(
				session -> {
					ConcreteEntity entity = new ConcreteEntity();
					session.persist( entity );

					LazyAbstractEntityReference reference = new LazyAbstractEntityReference( entity );
					session.persist( reference );
					Integer id = reference.getId();

					session.flush();
					return id;
				}
		);


		scope.inTransaction(
				session -> {
					// load a proxified version of the entity into the session: the proxy is based on the AbstractEntity class
					// as the reference class property is of type AbstractEntity.
					LazyAbstractEntityReference reference = session.get(
							LazyAbstractEntityReference.class,
							entityReferenceId
					);
					AbstractEntity abstractEntityProxy = reference.getEntity();

					assertTrue( ( abstractEntityProxy instanceof HibernateProxy ) && !Hibernate.isInitialized(
							abstractEntityProxy ) );
					Hibernate.initialize( abstractEntityProxy );
					assertTrue( Hibernate.isInitialized( abstractEntityProxy ) );

					// load the concrete class via session.load to trigger the StatefulPersistenceContext.narrowProxy code
					ConcreteEntity concreteEntityProxy = session.getReference(
							ConcreteEntity.class,
							abstractEntityProxy.getId()
					);

					// the new proxy created should be initialized
					assertTrue( Hibernate.isInitialized( concreteEntityProxy ) );
					assertTrue( session.contains( concreteEntityProxy ) );

					// clean up
					session.remove( reference );
					session.remove( concreteEntityProxy );
				}
		);
	}

	@Test
	@JiraKey("HHH-21551")
	public void detachingOldProxyKeepsReplacementManaged(SessionFactoryScope scope) {
		final var id = persistConcreteEntity( scope );
		scope.inTransaction( session -> {
			final var proxy = session.getReference( AbstractEntity.class, id );
			Hibernate.initialize( proxy );
			final var concrete = session.find( ConcreteEntity.class, id );
			assertSame( Hibernate.unproxy( proxy ), concrete );
			session.detach( concrete );
			assertFalse( session.contains( proxy ) );

			final var replacement = session.find( ConcreteEntity.class, id );
			assertNotSame( concrete, replacement );
			replacement.setContent( "updated" );
			session.detach( proxy );
			assertTrue( session.contains( replacement ) );
		} );
		scope.inTransaction( session -> {
			final var reloaded = session.find( ConcreteEntity.class, id );
			assertEquals( "updated", reloaded.getContent() );
			session.remove( reloaded );
		} );
	}

	@Test
	@JiraKey("HHH-21551")
	public void detachingOldProxyDetachesItsOwnEntity(SessionFactoryScope scope) {
		final var id = persistConcreteEntity( scope );
		scope.inTransaction( session -> {
			final var proxy = session.getReference( AbstractEntity.class, id );
			Hibernate.initialize( proxy );
			final var concrete = session.find( ConcreteEntity.class, id );
			session.detach( proxy );
			assertFalse( session.contains( proxy ) );
			assertFalse( session.contains( concrete ) );
			concrete.setContent( "ignored" );
		} );
		scope.inTransaction( session -> {
			final var reloaded = session.find( ConcreteEntity.class, id );
			assertEquals( "text", reloaded.getContent() );
			session.remove( reloaded );
		} );
	}

	private static Integer persistConcreteEntity(SessionFactoryScope scope) {
		return scope.fromTransaction( session -> {
			final var entity = new ConcreteEntity();
			entity.setContent( "text" );
			session.persist( entity );
			return entity.getId();
		} );
	}

}
