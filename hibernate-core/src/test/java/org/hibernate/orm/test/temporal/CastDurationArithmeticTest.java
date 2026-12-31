package org.hibernate.orm.test.temporal;

import java.time.Duration;
import java.time.LocalDateTime;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = CastDurationArithmeticTest.Event.class)
@SessionFactory
class CastDurationArithmeticTest {
	private static final LocalDateTime MOMENT = LocalDateTime.of( 2024, 5, 6, 10, 30 );
	private static final Duration DELTA = Duration.ofHours( 2 );

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Event( 1L, MOMENT ) ) );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery( "delete from DurationArithmeticEvent" ).executeUpdate() );
	}

	@Test
	void addition(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( MOMENT.plus( DELTA ), session.createSelectionQuery(
				"select e.moment + cast(:p as Duration) from DurationArithmeticEvent e", LocalDateTime.class )
				.setParameter( "p", DELTA ).getSingleResult() ) );
	}

	@Test
	void subtraction(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( MOMENT.minus( DELTA ), session.createSelectionQuery(
				"select e.moment - cast(:p as Duration) from DurationArithmeticEvent e", LocalDateTime.class )
				.setParameter( "p", DELTA ).getSingleResult() ) );
	}

	@Test
	void scaledDuration(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( MOMENT.minus( DELTA.multipliedBy( 2 ) ), session.createSelectionQuery(
				"select e.moment - 2 * cast(:p as Duration) from DurationArithmeticEvent e", LocalDateTime.class )
				.setParameter( "p", DELTA ).getSingleResult() ) );
	}

	@Test
	void fractionalDuration(SessionFactoryScope scope) {
		final var delta = Duration.ofMillis( 123 );
		scope.inTransaction( session -> assertEquals( MOMENT.plus( delta ), session.createSelectionQuery(
				"select e.moment + cast(:p as Duration) from DurationArithmeticEvent e", LocalDateTime.class )
				.setParameter( "p", delta ).getSingleResult() ) );
	}

	@Test
	void castDurationPath(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( MOMENT.plus( DELTA ), session.createSelectionQuery(
				"select e.moment + cast(e.delta as Duration) from DurationArithmeticEvent e", LocalDateTime.class )
				.getSingleResult() ) );
	}

	@Test
	void literalDuration(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( MOMENT.plus( DELTA ), session.createSelectionQuery(
				"select e.moment + 2 hour from DurationArithmeticEvent e", LocalDateTime.class ).getSingleResult() ) );
	}

	@Test
	void standaloneCast(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( DELTA, session.createSelectionQuery(
				"select cast(:p as Duration)", Duration.class ).setParameter( "p", DELTA ).getSingleResult() ) );
	}

	@Entity(name = "DurationArithmeticEvent")
	static class Event {
		@Id
		Long id;
		LocalDateTime moment;
		Duration delta;

		Event() {
		}

		Event(Long id, LocalDateTime moment) {
			this.id = id;
			this.moment = moment;
			this.delta = DELTA;
		}
	}
}
