package org.hibernate.orm.test.accessor;

import java.lang.reflect.InvocationTargetException;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.query.sqm.sql.internal.InstantiationException;
import org.hibernate.orm.test.accessor.support.CountingAccessorService;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

@JiraKey("HHH-21349")
@ServiceRegistry(services = @ServiceRegistry.Service(role = PropertyAccessorService.class, impl = CountingAccessorService.class))
@DomainModel(annotatedClasses = ProjectionAccessorTest.Item.class)
@SessionFactory
public class ProjectionAccessorTest {

	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, "one", 10 ) );
			session.persist( new Item( 2, null, 20 ) );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void hqlConstructorProjection(SessionFactoryScope scope) {
		final var service = countingService( scope );
		final int before = service.getInstantiations( Dto.class );
		scope.inTransaction( session -> {
			final var results = session.createSelectionQuery(
					"select new " + Dto.class.getName() + "(i.label, i.quantity) from ProjectionItem i order by i.id",
					Dto.class
			).getResultList();
			assertEquals( List.of( new Dto( "one", 10 ), new Dto( null, 20 ) ), results );
		} );
		assertEquals( 2, service.getInstantiations( Dto.class ) - before );
	}

	@Test
	void criteriaConstructorProjection(SessionFactoryScope scope) {
		final var service = countingService( scope );
		final int before = service.getInstantiations( Dto.class );
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var query = builder.createQuery( Dto.class );
			final var root = query.from( Item.class );
			query.select( builder.construct( Dto.class, root.get( "label" ), root.get( "quantity" ) ) );
			query.orderBy( builder.asc( root.get( "id" ) ) );
			assertEquals( List.of( new Dto( "one", 10 ), new Dto( null, 20 ) ), session.createSelectionQuery( query ).getResultList() );
		} );
		assertEquals( 2, service.getInstantiations( Dto.class ) - before );
	}

	@Test
	void constructorExceptionPreservesCause(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var failure = assertThrows( InstantiationException.class, () -> session.createSelectionQuery(
					"select new " + FailingDto.class.getName() + "(i.quantity) from ProjectionItem i",
					FailingDto.class
			).getResultList() );
			assertInstanceOf( IllegalStateException.class, failure.getCause() );
			assertEquals( "constructor failure", failure.getCause().getMessage() );
		} );
	}

	@Test
	void constructorErrorPreservesCause(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var failure = assertThrows( InstantiationException.class, () -> session.createSelectionQuery(
					"select new " + ErrorDto.class.getName() + "(i.quantity) from ProjectionItem i",
					ErrorDto.class
			).getResultList() );
			assertInstanceOf( AssertionError.class, failure.getCause() );
			assertEquals( "constructor error", failure.getCause().getMessage() );
		} );
	}

	@Test
	void nonPublicConstructor(SessionFactoryScope scope) {
		final var service = countingService( scope );
		final int before = service.getInstantiations( PrivateDto.class );
		scope.inTransaction( session -> {
			final var results = session.createSelectionQuery(
					"select new " + PrivateDto.class.getName() + "(i.quantity) from ProjectionItem i order by i.id",
					PrivateDto.class
			).getResultList();
			assertEquals( List.of( 10, 20 ), results.stream().map( dto -> dto.quantity ).toList() );
		} );
		assertEquals( 2, service.getInstantiations( PrivateDto.class ) - before );
	}

	@Test
	void primitiveWidening(SessionFactoryScope scope) {
		final var service = countingService( scope );
		final int before = service.getInstantiations( WideDto.class );
		scope.inTransaction( session -> {
			final var results = session.createSelectionQuery(
					"select new " + WideDto.class.getName() + "(i.quantity) from ProjectionItem i order by i.id",
					WideDto.class
			).getResultList();
			assertEquals( List.of( new WideDto( 10L ), new WideDto( 20L ) ), results );
		} );
		assertEquals( 2, service.getInstantiations( WideDto.class ) - before );
	}

	@Test
	void constructorInvocationTargetExceptionPreservesCause(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var failure = assertThrows( InstantiationException.class, () -> session.createSelectionQuery(
					"select new " + WrappedDto.class.getName() + "(i.quantity) from ProjectionItem i",
					WrappedDto.class
			).getResultList() );
			final var cause = assertInstanceOf( InvocationTargetException.class, failure.getCause() );
			assertEquals( "wrapped constructor failure", cause.getCause().getMessage() );
		} );
	}

	private static CountingAccessorService countingService(SessionFactoryScope scope) {
		return (CountingAccessorService) scope.getSessionFactory().getServiceRegistry()
				.requireService( PropertyAccessorService.class );
	}

	public record Dto(String label, int quantity) {
	}

	public static class FailingDto {
		public FailingDto(int quantity) {
			throw new IllegalStateException( "constructor failure" );
		}
	}

	public static class ErrorDto {
		public ErrorDto(int quantity) {
			throw new AssertionError( "constructor error" );
		}
	}

	private static class PrivateDto {
		private final int quantity;

		private PrivateDto(int quantity) {
			this.quantity = quantity;
		}
	}

	public record WideDto(long quantity) {
	}

	public static class WrappedDto {
		public WrappedDto(int quantity) throws InvocationTargetException {
			throw new InvocationTargetException( new IllegalStateException( "wrapped constructor failure" ) );
		}
	}

	@Entity(name = "ProjectionItem")
	static class Item {
		@Id
		int id;
		String label;
		int quantity;

		Item() {
		}

		Item(int id, String label, int quantity) {
			this.id = id;
			this.label = label;
			this.quantity = quantity;
		}
	}
}
