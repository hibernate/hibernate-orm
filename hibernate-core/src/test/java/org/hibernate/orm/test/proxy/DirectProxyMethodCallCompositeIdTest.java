package org.hibernate.orm.test.proxy;

import java.io.Serializable;
import java.util.Objects;

import org.hibernate.Hibernate;
import org.hibernate.annotations.processing.Exclude;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proxies of entities with a virtual embedded identifier keep the interceptor dispatch,
 * which runs methods of the identifier against the identifier. An {@code @IdClass} keeps
 * the identifier apart from the entity, so its proxies call the entity directly.
 * <p>
 * Excluded from Hibernate Processor, which would generate an {@code @IdClass} for {@link Reservation}.
 */
@Jira("https://hibernate.atlassian.net/browse/HHH-21402")
@Exclude
@DomainModel(annotatedClasses = {
		DirectProxyMethodCallCompositeIdTest.Loan.class,
		DirectProxyMethodCallCompositeIdTest.Reservation.class
})
@SessionFactory
public class DirectProxyMethodCallCompositeIdTest {

	private static final long BOOK_ID = 1L;
	private static final long READER_ID = 2L;
	private static final StackWalker STACK_WALKER = StackWalker.getInstance( RETAIN_CLASS_REFERENCE );

	private static Class<?> lastCaller;

	@BeforeAll
	static void createLoanAndReservation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Loan( BOOK_ID, READER_ID, "overdue" ) );
			session.persist( new Reservation( BOOK_ID, READER_ID, "waiting" ) );
		} );
	}

	@AfterAll
	static void dropLoanAndReservation(SessionFactoryScope scope) {
		scope.dropData();
	}

	@BeforeEach
	void forgetCaller() {
		lastCaller = null;
	}

	@Test
	void idClassEntityIsCalledDirectly(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Loan loan = session.getReference( Loan.class, new LoanId( BOOK_ID, READER_ID ) );
			Hibernate.initialize( loan );

			assertThat( loan.getBookId() ).isEqualTo( BOOK_ID );
			assertThat( loan.describe() ).isEqualTo( "loan 1/2 overdue" );
			assertThat( lastCaller ).isSameAs( loan.getClass() );
		} );
	}

	@Test
	void virtualIdentifierEntityKeepsInterceptorDispatch(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Reservation reservation =
					session.getReference( Reservation.class, new Reservation( BOOK_ID, READER_ID, null ) );
			Hibernate.initialize( reservation );

			assertThat( reservation.getReaderId() ).isEqualTo( READER_ID );
			assertThat( reservation.describe() ).isEqualTo( "reservation 1/2 waiting" );
			assertThat( lastCaller ).isNotSameAs( reservation.getClass() );
		} );
	}

	private static void recordCaller() {
		lastCaller = STACK_WALKER.walk( frames -> frames.skip( 2 ).findFirst() )
				.orElseThrow()
				.getDeclaringClass();
	}

	public record LoanId(Long bookId, Long readerId) {
	}

	@Entity(name = "Loan")
	@IdClass(LoanId.class)
	public static class Loan {
		@Id
		private Long bookId;
		@Id
		private Long readerId;
		private String status;

		protected Loan() {
		}

		public Loan(Long bookId, Long readerId, String status) {
			this.bookId = bookId;
			this.readerId = readerId;
			this.status = status;
		}

		public Long getBookId() {
			return bookId;
		}

		public String describe() {
			recordCaller();
			return "loan " + bookId + "/" + readerId + " " + status;
		}
	}

	@Entity(name = "Reservation")
	public static class Reservation implements Serializable {
		@Id
		private Long bookId;
		@Id
		private Long readerId;
		private String status;

		protected Reservation() {
		}

		public Reservation(Long bookId, Long readerId, String status) {
			this.bookId = bookId;
			this.readerId = readerId;
			this.status = status;
		}

		public Long getReaderId() {
			return readerId;
		}

		public String describe() {
			recordCaller();
			return "reservation " + bookId + "/" + readerId + " " + status;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Reservation reservation
					&& Objects.equals( bookId, reservation.bookId )
					&& Objects.equals( readerId, reservation.readerId );
		}

		@Override
		public int hashCode() {
			return Objects.hash( bookId, readerId );
		}
	}
}
