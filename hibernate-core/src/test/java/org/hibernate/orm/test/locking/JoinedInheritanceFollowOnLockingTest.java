package org.hibernate.orm.test.locking;

import org.hibernate.Locking;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.lock.PessimisticLockStyle;
import org.hibernate.dialect.lock.internal.LockingSupportParameterized;
import org.hibernate.dialect.lock.spi.LockTimeoutType;
import org.hibernate.dialect.lock.spi.LockingSupport;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.lock.spi.RowLockStrategy;
import org.hibernate.query.IllegalQueryOperationException;

import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.AvailableSettings.DIALECT;
import static org.hibernate.jpa.HibernateHints.HINT_FOLLOW_ON_STRATEGY;

// Exercise dialects that cannot lock joins in the default H2 test run, too.
@RequiresDialect(H2Dialect.class)
@Jpa(
		annotatedClasses = {
				JoinedInheritancePessimisticLockingTest.BaseThing.class,
				JoinedInheritancePessimisticLockingTest.ConcreteThing.class,
				JoinedInheritancePessimisticLockingTest.AnotherConcreteThing.class
		},
		properties = @Setting(name = DIALECT,
				value = "org.hibernate.orm.test.locking.JoinedInheritanceFollowOnLockingTest$NoJoinLockingDialect"),
		useCollectingStatementInspector = true
)
@Jira("https://hibernate.atlassian.net/browse/HHH-21311")
public class JoinedInheritanceFollowOnLockingTest extends JoinedInheritancePessimisticLockingTest {
	@Test
	void usesSeparateLockStatements(EntityManagerFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( entityManager -> entityManager.find( ConcreteThing.class, 1L, PESSIMISTIC_WRITE ) );
		assertThat( inspector.getSqlQueries() ).anySatisfy( sql -> {
			assertThat( sql ).contains( " join " ).doesNotContain( " for update" );
		} );
		assertThat( inspector.getSqlQueries() ).anySatisfy( sql -> {
			assertThat( sql ).contains( " for update" ).doesNotContain( " join " );
		} );
	}

	@Test
	void rejectsDisallowedFollowOnLocking(EntityManagerFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( entityManager -> assertThatThrownBy( () -> entityManager.createQuery(
				"from ConcreteThing", ConcreteThing.class )
				.setLockMode( PESSIMISTIC_WRITE )
				.setHint( HINT_FOLLOW_ON_STRATEGY, Locking.FollowOn.DISALLOW )
				.getResultList() )
				.hasCauseInstanceOf( IllegalQueryOperationException.class ) );
		assertThat( inspector.getSqlQueries() ).isEmpty();
	}

	@Test
	void honorsIgnoredFollowOnLocking(EntityManagerFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( entityManager -> assertThat( entityManager.createQuery(
				"from ConcreteThing", ConcreteThing.class )
				.setLockMode( PESSIMISTIC_WRITE )
				.setHint( HINT_FOLLOW_ON_STRATEGY, Locking.FollowOn.IGNORE )
				.getResultList() ).hasSize( 1 ) );
		assertThat( inspector.getSqlQueries() ).singleElement()
				.asString().contains( " join " ).doesNotContain( " for update" );
	}

	public static class NoJoinLockingDialect extends H2Dialect {
		private static final LockingSupport LOCKING_SUPPORT = new LockingSupportParameterized(
				PessimisticLockStyle.CLAUSE, RowLockStrategy.NONE,
				LockTimeoutType.NONE, LockTimeoutType.NONE, LockTimeoutType.NONE,
				OuterJoinLockingType.UNSUPPORTED, false, true );

		@Override
		public LockingSupport getLockingSupport() {
			return LOCKING_SUPPORT;
		}
	}
}
