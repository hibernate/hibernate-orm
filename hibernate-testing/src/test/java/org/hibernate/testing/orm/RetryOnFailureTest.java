package org.hibernate.testing.orm;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.CacheMode;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.OnRetry;
import org.hibernate.testing.orm.junit.OracleTableUnavailable;
import org.hibernate.testing.orm.junit.RetryCondition;
import org.hibernate.testing.orm.junit.RetryOnFailure;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SharedDataHandling;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request;

/// Tests for [RetryOnFailure]. Each fixture is run through the JUnit launcher
/// and counts how often its methods are invoked.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-21520")
public class RetryOnFailureTest {
	private static final String FIXTURE_PARAMETER = "hibernate.testing.retry.fixture";

	private static int bodyCalls;
	private static int setupCalls;

	@Test
	void retriesMatchingFailure() {
		verify( MatchingFixture.class, 1, 0 );
		assertThat( bodyCalls ).isEqualTo( 2 );
	}

	@Test
	void retriesMatchingSqlErrorCodeInCause() {
		verify( SqlErrorCodeFixture.class, 1, 0 );
		assertThat( bodyCalls ).isEqualTo( 2 );
	}

	@Test
	void doesNotRetryOtherSqlErrorCode() {
		verify( OtherSqlErrorCodeFixture.class, 0, 1 );
		assertThat( bodyCalls ).isEqualTo( 1 );
	}

	@Test
	void appliesEachRepeatedAnnotation() {
		verify( RepeatedFixture.class, 2, 0 );
		assertThat( bodyCalls ).isEqualTo( 4 );
	}

	@Test
	void reportsFailureOnceRetriesAreExhausted() {
		final var messages = verify( ExhaustedFixture.class, 0, 1 );
		assertThat( bodyCalls ).isEqualTo( 3 );
		assertThat( messages ).contains( "not yet 3" );
	}

	@Test
	void retriesBeforeAllMethod() {
		verify( BeforeAllFixture.class, 1, 0 );
		assertThat( setupCalls ).isEqualTo( 2 );
		assertThat( bodyCalls ).isEqualTo( 1 );
	}

	@Test
	void retriesBeforeEachMethod() {
		verify( BeforeEachFixture.class, 1, 0 );
		assertThat( setupCalls ).isEqualTo( 2 );
		assertThat( bodyCalls ).isEqualTo( 1 );
	}

	@Test
	void methodRuleKeepsDataDespiteClassRule() {
		verify( KeepFixture.class, 1, 0 );
		assertThat( bodyCalls ).isEqualTo( 2 );
	}

	@Test
	void truncatesCommittedRowsAndEvictsCache() {
		verify( TruncateFixture.class, 1, 0 );
		assertThat( bodyCalls ).isEqualTo( 2 );
	}

	@Test
	void recreatesInheritedFixtureWithInjectedScope() {
		verify( RecreateFixture.class, 1, 0 );
		assertThat( setupCalls ).isEqualTo( 2 );
		assertThat( bodyCalls ).isEqualTo( 2 );
	}

	@Test
	void retriesFailedInitializerOnlyOnce() {
		verify( InitializerFixture.class, 1, 0 );
		assertThat( setupCalls ).isEqualTo( 2 );
		assertThat( bodyCalls ).isOne();
	}

	@Test
	void runsDedicatedRecoveryForBeforeEach() {
		verify( DedicatedFixture.class, 1, 0 );
		assertThat( setupCalls ).isEqualTo( 2 );
		assertThat( bodyCalls ).isOne();
	}

	@Test
	void rejectsInvalidRecoveryBeforeRetrying() {
		for ( var fixture : List.of( MissingFixture.class, AmbiguousFixture.class, UnrelatedSetupFixture.class ) ) {
			final var messages = verify( fixture, 0, 1 );
			assertThat( messages ).contains( "not yet 1" );
			assertThat( messages ).anyMatch( message -> message.contains( "@OnRetry" ) || message.contains( "@BeforeAll" ) );
			assertThat( bodyCalls ).isOne();
		}
	}

	@Test
	void recoveryFailurePreservesOriginalFailure() {
		final var messages = verify( FailedRecoveryFixture.class, 0, 1 );
		assertThat( messages ).contains( "not yet 1", "recovery failed" );
		assertThat( setupCalls ).isOne();
		assertThat( bodyCalls ).isOne();
	}

	@Test
	void ignoresRulesOutsideDialectVersionRange() {
		assertThat( verify( VersionFixture.class, 0, 1 ) ).contains( "not yet 1" );
		assertThat( bodyCalls ).isOne();
	}

	@Test
	void failsClearlyWithoutSessionFactoryScope() {
		assertThat( verify( NoScopeFixture.class, 0, 1 ) ).anySatisfy( message -> assertThat( message )
				.contains( NoScopeFixture.class.getName() + ".test" )
				.contains( "no SessionFactoryScope is available" )
				.contains( "@SessionFactory" ) );
		assertThat( bodyCalls ).isZero();
	}

	private static List<String> verify(Class<?> fixture, long succeeded, long failed) {
		bodyCalls = 0;
		setupCalls = 0;
		final var summary = new SummaryGeneratingListener();
		final List<String> messages = new ArrayList<>();
		try ( var session = LauncherFactory.openSession() ) {
			session.getLauncher().execute(
					request().selectors( selectClass( fixture ) )
							.configurationParameter( FIXTURE_PARAMETER, "true" )
							.build(),
					summary,
					new TestExecutionListener() {
						@Override
						public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
							result.getThrowable().ifPresent( failure -> {
								for ( var cause = failure; cause != null; cause = cause.getCause() ) {
									messages.add( String.valueOf( cause.getMessage() ) );
									for ( var suppressed : cause.getSuppressed() ) {
										messages.add( suppressed.getMessage() );
									}
								}
							} );
						}
					}
			);
		}
		assertThat( summary.getSummary().getTestsSucceededCount() ).as( messages.toString() ).isEqualTo( succeeded );
		assertThat( summary.getSummary().getTotalFailureCount() ).as( messages.toString() ).isEqualTo( failed );
		return messages;
	}

	private static void failUntilCall(int passingCall) {
		bodyCalls++;
		if ( bodyCalls < passingCall ) {
			throw new IllegalStateException( "not yet " + bodyCalls );
		}
	}

	private static void failWithSqlErrorCodeOnce(int errorCode) {
		bodyCalls++;
		if ( bodyCalls == 1 ) {
			throw new RuntimeException( "wrapper", new SQLException( "table or view does not exist", "42000", errorCode ) );
		}
	}

	public static class NotYet implements RetryCondition {
		@Override
		public boolean shouldRetry(Throwable failure) {
			return failure instanceof IllegalStateException;
		}
	}

	/// Prevents the intentionally failing fixtures from running during normal suite discovery.
	public static class OnlyLaunchedFixture implements ExecutionCondition {
		@Override
		public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
			return context.getConfigurationParameter( FIXTURE_PARAMETER ).filter( "true"::equals ).isPresent()
					? ConditionEvaluationResult.enabled( "Launched by RetryOnFailureTest" )
					: ConditionEvaluationResult.disabled( "RetryOnFailureTest fixture" );
		}
	}

	@ExtendWith(OnlyLaunchedFixture.class)
	@SessionFactory
	@DomainModel
	public abstract static class ScopedFixture {
	}

	@ExtendWith(OnlyLaunchedFixture.class)
	public static class NoScopeFixture {
		@Test
		@RetryOnFailure(condition = NotYet.class, reason = "fixture")
		void test() {
			failUntilCall( 2 );
		}
	}

	public static class MatchingFixture extends ScopedFixture {
		@Test
		@RetryOnFailure(condition = NotYet.class, reason = "fixture")
		void test() {
			failUntilCall( 2 );
		}
	}

	public static class SqlErrorCodeFixture extends ScopedFixture {
		@Test
		@RetryOnFailure(condition = OracleTableUnavailable.class, reason = "fixture")
		void test() {
			failWithSqlErrorCodeOnce( 942 );
		}
	}

	public static class OtherSqlErrorCodeFixture extends ScopedFixture {
		@Test
		@RetryOnFailure(condition = OracleTableUnavailable.class, reason = "fixture")
		void test() {
			failWithSqlErrorCodeOnce( 1400 );
		}
	}

	public static class RepeatedFixture extends ScopedFixture {
		private int calls;

		@BeforeEach
		void resetCalls() {
			calls = 0;
		}

		@Test
		@RetryOnFailure(condition = OracleTableUnavailable.class, reason = "fixture")
		@RetryOnFailure(condition = NotYet.class, reason = "fixture")
		void failsWithFirstCondition() {
			bodyCalls++;
			if ( ++calls == 1 ) {
				throw new RuntimeException( new SQLException( "table or view does not exist", "42000", 942 ) );
			}
		}

		@Test
		@RetryOnFailure(condition = OracleTableUnavailable.class, reason = "fixture")
		@RetryOnFailure(condition = NotYet.class, reason = "fixture")
		void failsWithSecondCondition() {
			bodyCalls++;
			if ( ++calls == 1 ) {
				throw new IllegalStateException( "not yet" );
			}
		}
	}

	public static class ExhaustedFixture extends ScopedFixture {
		@Test
		@RetryOnFailure(condition = NotYet.class, maxRetries = 2, reason = "fixture")
		void test() {
			failUntilCall( 10 );
		}
	}

	@RetryOnFailure(condition = NotYet.class, reason = "fixture")
	public static class BeforeAllFixture extends ScopedFixture {
		@BeforeAll
		static void setup() {
			setupCalls++;
			if ( setupCalls == 1 ) {
				throw new IllegalStateException( "setup not yet" );
			}
		}

		@Test
		void test() {
			bodyCalls++;
		}
	}

	@RetryOnFailure(condition = NotYet.class, reason = "fixture")
	public static class BeforeEachFixture extends ScopedFixture {
		@BeforeEach
		void setup() {
			setupCalls++;
			if ( setupCalls == 1 ) {
				throw new IllegalStateException( "setup not yet" );
			}
		}

		@Test
		void test() {
			bodyCalls++;
		}
	}

	@Entity(name = "RetryItem")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	public static class RetryItem {
		@Id
		int id;

		RetryItem() {
		}

		RetryItem(int id) {
			this.id = id;
		}
	}

	@DomainModel(annotatedClasses = RetryItem.class)
	public abstract static class DataFixture extends ScopedFixture {
		void insert(SessionFactoryScope scope, int id) {
			scope.inTransaction( session -> session.persist( new RetryItem( id ) ) );
		}
	}

	@RetryOnFailure(condition = NotYet.class, reason = "fixture", sharedData = SharedDataHandling.TRUNCATE)
	public static class KeepFixture extends DataFixture {
		@Test
		@RetryOnFailure(condition = NotYet.class, reason = "fixture")
		void test(SessionFactoryScope scope) {
			if ( ++bodyCalls == 1 ) {
				insert( scope, 1 );
				throw new IllegalStateException( "first attempt" );
			}
			scope.inTransaction( session -> {
				session.setCacheMode( CacheMode.IGNORE );
				assertThat( session.find( RetryItem.class, 1 ) ).isNotNull();
			} );
		}
	}

	public static class TruncateFixture extends DataFixture {
		@ParameterizedTest
		@ValueSource(ints = 7)
		@RetryOnFailure(
				condition = NotYet.class,
				reason = "fixture",
				majorVersion = 0,
				versionMatchMode = VersionMatchMode.SAME_OR_NEWER,
				sharedData = SharedDataHandling.TRUNCATE
		)
		void test(int id, SessionFactoryScope scope) {
			final var cache = scope.getSessionFactory().getCache();
			assertThat( cache.containsEntity( RetryItem.class, id ) ).isFalse();
			insert( scope, id );
			assertThat( cache.containsEntity( RetryItem.class, id ) ).isTrue();
			failUntilCall( 2 );
		}
	}

	public abstract static class SharedFixture extends DataFixture {
		@BeforeAll
		@OnRetry
		void prepareData(SessionFactoryScope scope) {
			setupCalls++;
			insert( scope, 1 );
		}
	}

	public static class RecreateFixture extends SharedFixture {
		@Test
		@RetryOnFailure(condition = NotYet.class, reason = "fixture", sharedData = SharedDataHandling.RECREATE)
		void test(SessionFactoryScope scope) {
			scope.inTransaction( session -> assertThat( session.find( RetryItem.class, 1 ) ).isNotNull() );
			insert( scope, 2 );
			failUntilCall( 2 );
		}
	}

	@RetryOnFailure(condition = NotYet.class, reason = "fixture", sharedData = SharedDataHandling.RECREATE)
	public static class InitializerFixture extends DataFixture {
		@BeforeAll
		@OnRetry
		void prepareData(SessionFactoryScope scope) {
			insert( scope, 1 );
			if ( ++setupCalls == 1 ) {
				throw new IllegalStateException( "setup failed" );
			}
		}

		@Test
		void test() {
			bodyCalls++;
		}
	}

	@RetryOnFailure(condition = NotYet.class, reason = "fixture", sharedData = SharedDataHandling.RECREATE)
	public static class DedicatedFixture extends DataFixture {
		@OnRetry
		void recover(SessionFactoryScope scope) {
			insert( scope, 1 );
		}

		@BeforeEach
		void setup(SessionFactoryScope scope) {
			if ( ++setupCalls == 1 ) {
				throw new IllegalStateException( "setup failed" );
			}
			scope.inTransaction( session -> assertThat( session.find( RetryItem.class, 1 ) ).isNotNull() );
		}

		@Test
		void test() {
			bodyCalls++;
		}
	}

	@RetryOnFailure(condition = NotYet.class, reason = "fixture", sharedData = SharedDataHandling.RECREATE)
	public abstract static class RecoveryFixture extends ScopedFixture {
		@Test
		void test() {
			failUntilCall( 2 );
		}
	}

	public static class MissingFixture extends RecoveryFixture {
	}

	public static class AmbiguousFixture extends RecoveryFixture {
		@OnRetry
		void first() {
		}

		@OnRetry
		void second() {
		}
	}

	public static class UnrelatedSetupFixture extends RecoveryFixture {
		@BeforeAll
		void setup() {
			failUntilCall( 2 );
		}

		@OnRetry
		void recover() {
		}
	}

	public static class FailedRecoveryFixture extends RecoveryFixture {
		@OnRetry
		void recover() {
			setupCalls++;
			throw new IllegalStateException( "recovery failed" );
		}
	}

	public static class VersionFixture extends ScopedFixture {
		@Test
		@RetryOnFailure(
				condition = NotYet.class,
				reason = "fixture",
				majorVersion = 0,
				versionMatchMode = VersionMatchMode.OLDER
		)
		void test() {
			failUntilCall( 2 );
		}
	}
}
