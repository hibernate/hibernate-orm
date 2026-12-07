package org.hibernate.orm.test.type.temporal.preservation;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/// Faults exercise orchestration ownership independently of successful temporal reconstruction.
///
/// @author Steve Ebersole
@RequiresDialect(value = H2Dialect.class, matchSubTypes = false)
@ResourceLock("temporal-preservation-child-process")
class TemporalPreservationProcessFailureTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void timeoutReapsWriterAndDoesNotLaunchReader() throws Exception {
		var harness = new TemporalPreservationProcessHarness( false, "timeout" );
		try ( harness ) {
			assertThatThrownBy( () -> harness.launch( "writer" ) )
					.isInstanceOf( TemporalPreservationProcessHarness.PhaseFailure.class )
					.hasMessageContaining( "INJECTED-WRITER-TIMEOUT" );
			assertThat( harness.processes ).hasSize( 1 ).allMatch( process -> !process.isAlive() );
			assertThat( harness.readers ).isZero();
		}
		assertThat( Files.exists( harness.privateDirectory ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void nonzeroWriterDoesNotLaunchReader() throws Exception {
		var harness = new TemporalPreservationProcessHarness( false, "nonzero" );
		try ( harness ) {
			assertThatThrownBy( () -> harness.launch( "writer" ) )
					.isInstanceOf( TemporalPreservationProcessHarness.PhaseFailure.class )
					.hasMessageContaining( "INJECTED-WRITER-NONZERO" );
			assertThat( harness.processes ).hasSize( 1 ).allMatch( process -> !process.isAlive() );
			assertThat( harness.readers ).isZero();
		}
		assertThat( Files.exists( harness.privateDirectory ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void readerRejectsAnotherRunsToken() throws Exception {
		var harness = new TemporalPreservationProcessHarness( false, "none" );
		try ( harness ) {
			harness.launch( "writer" );
			harness.config.setProperty( "expected.token", "another-run" );
			assertThatThrownBy( () -> harness.launch( "reader" ) )
					.isInstanceOf( TemporalPreservationProcessHarness.PhaseFailure.class )
					.hasMessageContaining( "HANDOFF-OWNER-TOKEN" );
			assertThat( Files.exists( harness.reports.resolve( "reader.properties" ) ) ).isFalse();
			var failure = TemporalPreservationProcessSupport.read( harness.reports.resolve( "reader.failure.properties" ) );
			assertThat( failure.getProperty( "failure.stage" ) ).isEqualTo( "ownership-before-temporal-hydration" );
			assertThat( failure.getProperty( "orm.validated" ) ).isEqualTo( "0" );
			assertThat( harness.readers ).isEqualTo( 1 );
		}
		assertThat( Files.exists( harness.privateDirectory ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void cleanupFailureIsSecondaryAndRealCleanupStillRuns() throws Exception {
		var harness = new TemporalPreservationProcessHarness( false, "none" );
		var primary = new IllegalStateException( "primary assertion" );
		try {
			Files.delete( harness.privateDirectory );
			var observed = catchThrowable( () -> {
				try ( harness ) {
					throw primary;
				}
			} );
			assertThat( observed ).isSameAs( primary );
			assertThat( observed.getSuppressed() ).singleElement().isInstanceOf( NoSuchFileException.class );
			var audit = TemporalPreservationProcessSupport.read( harness.reports.resolve( "cleanup.properties" ) );
			assertThat( audit.getProperty( "private.deleted" ) ).isEqualTo( "true" );
			assertThat( audit.getProperty( "cleanup.failures" ) ).isEqualTo( "1" );
			assertThat( audit.getProperty( "cleanup.success" ) ).isEqualTo( "false" );
			assertThat( audit.getProperty( "failure.0" ) ).contains( "NoSuchFileException" );
			assertThat( harness.processes ).isEmpty();
		}
		finally {
			harness.close();
		}
		assertThat( Files.exists( harness.privateDirectory ) ).isFalse();
	}
}
