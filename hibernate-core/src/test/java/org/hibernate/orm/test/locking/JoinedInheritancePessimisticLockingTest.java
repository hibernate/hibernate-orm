package org.hibernate.orm.test.locking;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Version;
import org.hibernate.Locking;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.jpa.HibernateHints.HINT_FOLLOW_ON_STRATEGY;

@SuppressWarnings("JUnitMalformedDeclaration")
@Jpa(
		annotatedClasses =  {
				JoinedInheritancePessimisticLockingTest.BaseThing.class,
				JoinedInheritancePessimisticLockingTest.ConcreteThing.class,
				JoinedInheritancePessimisticLockingTest.AnotherConcreteThing.class,
		},
		useCollectingStatementInspector = true
)
@Jira("https://hibernate.atlassian.net/browse/HHH-7315")
public class JoinedInheritancePessimisticLockingTest {

	@BeforeEach
	public void setup(EntityManagerFactoryScope scope) {
		scope.inTransaction(entityManager -> {
			var t1 = new ConcreteThing();
			t1.id = 1L;
			t1.name = "t1";
			t1.aProp = "abc";
			entityManager.persist( t1 );

			var t2 = new AnotherConcreteThing();
			t2.id = 2L;
			t2.name = "t2";
			t2.anotherProp = "def";
			entityManager.persist( t2 );
		} );
	}

	@AfterEach
	public void tearDown(EntityManagerFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void findWithLock(EntityManagerFactoryScope scope) {
		scope.inTransaction(entityManager -> {
			BaseThing t = entityManager.find( BaseThing.class, 1L, LockModeType.PESSIMISTIC_WRITE );
			assertEquals( LockModeType.PESSIMISTIC_WRITE, entityManager.getLockMode( t ) );
		});
	}

	@Test
	public void findThenLock(EntityManagerFactoryScope scope) {
		scope.inTransaction(entityManager -> {
			BaseThing t = entityManager.find( BaseThing.class, 1L );
			entityManager.lock( t, LockModeType.PESSIMISTIC_WRITE );
			assertEquals( LockModeType.PESSIMISTIC_WRITE, entityManager.getLockMode( t ) );
		});
	}

	@ParameterizedTest
	@EnumSource(value = LockModeType.class, names = {
			"PESSIMISTIC_READ", "PESSIMISTIC_WRITE", "PESSIMISTIC_FORCE_INCREMENT"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21311")
	public void findConcreteWithLock(LockModeType lockMode, EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var thing = entityManager.find( ConcreteThing.class, 1L, lockMode );
			assertEquals( lockMode, entityManager.getLockMode( thing ) );
			assertEquals( lockMode == LockModeType.PESSIMISTIC_FORCE_INCREMENT ? 1 : 0, thing.version );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = LockModeType.class, names = {
			"PESSIMISTIC_READ", "PESSIMISTIC_WRITE", "PESSIMISTIC_FORCE_INCREMENT"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21311")
	public void queryConcreteWithLock(LockModeType lockMode, EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			final var thing = entityManager.createQuery(
					"from ConcreteThing where id = :id", ConcreteThing.class )
					.setParameter( "id", 1L )
					.setLockMode( lockMode )
					.getSingleResult();
			assertEquals( lockMode, entityManager.getLockMode( thing ) );
			assertEquals( lockMode == LockModeType.PESSIMISTIC_FORCE_INCREMENT ? 1 : 0, thing.version );
		} );
	}

	@Test
	public void usesSeparateLockStatementsWhenJoinsCannotBeLocked(EntityManagerFactoryScope scope) {
		assumeFalse( scope.getDialect().getLockingSupport().getMetadata().supportsInnerJoins() );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( entityManager -> entityManager.find( ConcreteThing.class, 1L, LockModeType.PESSIMISTIC_WRITE ) );
		assertThat( inspector.getSqlQueries() ).anySatisfy( sql -> {
			assertThat( sql ).contains( " join " ).doesNotContain( " for update", " with lock" );
		} );
		assertThat( inspector.getSqlQueries() ).hasSizeGreaterThan( 1 );
		assertThat( inspector.getSqlQueries().subList( 1, inspector.getSqlQueries().size() ) )
				.allSatisfy( sql -> assertThat( sql ).doesNotContain( " join " ) );
	}

	@Test
	public void rejectsDisallowedFollowOnLockingForUnsupportedJoins(EntityManagerFactoryScope scope) {
		assumeFalse( scope.getDialect().getLockingSupport().getMetadata().supportsInnerJoins() );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( entityManager -> assertThatThrownBy( () -> entityManager.createQuery(
				"from ConcreteThing", ConcreteThing.class )
				.setLockMode( LockModeType.PESSIMISTIC_WRITE )
				.setHint( HINT_FOLLOW_ON_STRATEGY, Locking.FollowOn.DISALLOW )
				.getResultList() )
				.hasCauseInstanceOf( IllegalQueryOperationException.class ) );
		assertThat( inspector.getSqlQueries() ).isEmpty();
	}

	@Test
	public void honorsIgnoredFollowOnLockingForUnsupportedJoins(EntityManagerFactoryScope scope) {
		assumeFalse( scope.getDialect().getLockingSupport().getMetadata().supportsInnerJoins() );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( entityManager -> assertThat( entityManager.createQuery(
				"from ConcreteThing", ConcreteThing.class )
				.setLockMode( LockModeType.PESSIMISTIC_WRITE )
				.setHint( HINT_FOLLOW_ON_STRATEGY, Locking.FollowOn.IGNORE )
				.getResultList() ).hasSize( 1 ) );
		assertThat( inspector.getSqlQueries() ).singleElement()
				.asString().contains( " join " ).doesNotContain( " for update", " with lock" );
	}

	@Entity(name = "BaseThing")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static abstract class BaseThing  {
		@Id
		@Column(nullable = false)
		Long id;

		@Basic(optional = false)
		@Column(nullable = false)
		String name;

		@Version
		@Column(name = "version")
		int version;

	}
	@Entity(name = "ConcreteThing")
	public static class ConcreteThing extends BaseThing {
		@Basic(optional = false)
		@Column(nullable = false)
		String aProp;
	}


	@Entity(name = "AnotherConcreteThing")
	public static class AnotherConcreteThing extends BaseThing {
		@Basic(optional = false)
		@Column(nullable = false)
		String anotherProp;
	}
}
